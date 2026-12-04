package com.lanf.kds.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Redis Pub/Sub implementation of KdsCrossInstanceEventBus.
 * Distributes V2 realtime envelopes to all active cloud server instances.
 * Fault-tolerant: Redis outages never disrupt local execution or DB transactions.
 */
@Component
public class KdsRedisEventBus implements KdsCrossInstanceEventBus, MessageListener {

    private static final Logger log = LoggerFactory.getLogger(KdsRedisEventBus.class);
    public static final String REDIS_CHANNEL = "kds:events:broadcast";

    private final String instanceId = UUID.randomUUID().toString();
    private final List<KdsCrossInstanceEventListener> listeners = new CopyOnWriteArrayList<>();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired(required = false)
    private RedisConnectionFactory connectionFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${kds.event-bus.redis-enabled:true}")
    private boolean redisEnabled = true;

    private RedisMessageListenerContainer listenerContainer;

    @PostConstruct
    public synchronized void init() {
        if (!redisEnabled) {
            log.info("[kds/bus] Redis event bus explicitly disabled; single-instance local delivery only for instance={}", instanceId);
            return;
        }
        if (listenerContainer != null) return;
        if (connectionFactory != null) {
            RedisMessageListenerContainer candidate = null;
            try {
                candidate = createListenerContainer();
                candidate.setConnectionFactory(connectionFactory);
                candidate.addMessageListener(this, new ChannelTopic(REDIS_CHANNEL));
                candidate.afterPropertiesSet();
                candidate.start();
                listenerContainer = candidate;
                // start() enables asynchronous subscription/recovery; it does not prove Redis connectivity.
                log.info("[kds/bus] Redis event bus lifecycle started (subscription recovery enabled) for instance={}", instanceId);
            } catch (Exception e) {
                destroyContainer(candidate);
                log.warn("[kds/bus] Redis listener initialization failed; local delivery remains available but cross-instance subscription is unavailable: {}", e.getMessage());
            }
        } else {
            log.info("[kds/bus] No Redis connectionFactory available; operating in local mode for instance={}", instanceId);
        }
    }

    protected RedisMessageListenerContainer createListenerContainer() {
        return new RedisMessageListenerContainer();
    }

    @PreDestroy
    public synchronized void destroy() {
        RedisMessageListenerContainer container = listenerContainer;
        listenerContainer = null;
        destroyContainer(container);
    }

    private void destroyContainer(RedisMessageListenerContainer container) {
        if (container != null) {
            try {
                container.destroy();
            } catch (Exception e) {
                log.warn("[kds/bus] Failed to destroy Redis listener container: {}", e.getMessage());
            }
        }
    }

    @Override
    public String getInstanceId() {
        return instanceId;
    }

    @Override
    public void publish(int shopId, Map<String, Object> envelope) {
        if (!redisEnabled || envelope == null) return;
        try {
            Long eventSeq = null;
            Object seqObj = envelope.get("event_seq");
            if (seqObj instanceof Number) {
                eventSeq = ((Number) seqObj).longValue();
            }
            String eventId = (String) envelope.get("event_id");
            String json = objectMapper.writeValueAsString(envelope);
            KdsCrossInstanceEventMessage msg = new KdsCrossInstanceEventMessage(
                    instanceId,
                    shopId,
                    eventSeq,
                    eventId,
                    json,
                    System.currentTimeMillis()
            );
            if (redisTemplate != null) {
                String payload = objectMapper.writeValueAsString(msg);
                redisTemplate.convertAndSend(REDIS_CHANNEL, payload);
            }
        } catch (Exception e) {
            // Invariant: Event bus failure must NEVER break database cursor compensation or transaction
            log.warn("[kds/bus] Cross-instance event publish failed for shop={}: {}", shopId, e.getMessage());
        }
    }

    @Override
    public void registerListener(KdsCrossInstanceEventListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) return;
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            KdsCrossInstanceEventMessage eventMsg = objectMapper.readValue(json, KdsCrossInstanceEventMessage.class);
            if (eventMsg == null || instanceId.equals(eventMsg.getOriginInstanceId())) {
                // Ignore self-published events
                return;
            }
            for (KdsCrossInstanceEventListener listener : listeners) {
                try {
                    listener.onEvent(eventMsg);
                } catch (Exception ex) {
                    log.error("[kds/bus] Error notifying event listener: {}", ex.getMessage(), ex);
                }
            }
        } catch (Exception e) {
            log.warn("[kds/bus] Failed to deserialize cross-instance message: {}", e.getMessage());
        }
    }
}
