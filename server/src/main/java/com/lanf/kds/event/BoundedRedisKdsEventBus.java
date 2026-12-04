package com.lanf.kds.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Production publisher boundary: Redis I/O never runs on a business caller.
 * The existing subscriber owns instance identity and inbound listener delivery.
 * Dropped realtime hints are recovered through the authoritative DB event cursor.
 */
@Component
@Primary
public class BoundedRedisKdsEventBus implements KdsCrossInstanceEventBus {
    private static final Logger log = LoggerFactory.getLogger(BoundedRedisKdsEventBus.class);
    private static final long WARNING_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    @Autowired
    private KdsRedisEventBus subscriber;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Value("${kds.event-bus.redis-enabled:${KDS_EVENT_BUS_REDIS_ENABLED:true}}")
    private boolean redisEnabled = true;
    @Value("${kds.event-bus.publish-queue-capacity:${KDS_EVENT_BUS_PUBLISH_QUEUE_CAPACITY:256}}")
    private int publishQueueCapacity = 256;
    @Value("${kds.event-bus.publish-cooldown-ms:${KDS_EVENT_BUS_PUBLISH_COOLDOWN_MS:5000}}")
    private long publishCooldownMs = 5000;

    private LongSupplier monotonicClock = System::nanoTime;
    private volatile ThreadPoolExecutor publishExecutor;
    private volatile boolean closed;
    private volatile boolean coolingDown;
    private volatile long retryAtNanos;
    private boolean warningEmitted;
    private long nextWarningNanos;

    @PostConstruct
    public synchronized void init() {
        if (closed || !redisEnabled || publishExecutor != null) return;
        if (publishQueueCapacity < 1 || publishQueueCapacity > 65536) {
            throw new IllegalArgumentException("KDS Redis publish queue capacity must be between 1 and 65536");
        }
        if (publishCooldownMs < 1 || publishCooldownMs > 60000) {
            throw new IllegalArgumentException("KDS Redis publish cooldown must be between 1 and 60000 ms");
        }
        publishExecutor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(publishQueueCapacity), task -> {
                    Thread worker = new Thread(task, "kds-redis-publish-" + getInstanceId());
                    worker.setDaemon(true);
                    return worker;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public String getInstanceId() { return subscriber.getInstanceId(); }

    @Override
    public void registerListener(KdsCrossInstanceEventListener listener) { subscriber.registerListener(listener); }

    @Override
    public void publish(int shopId, Map<String, Object> envelope) {
        ThreadPoolExecutor executor = publishExecutor;
        if (!redisEnabled || closed || executor == null || redisTemplate == null || envelope == null || inCooldown()) return;
        try {
            // Only immutable JSON crosses the thread boundary, including nested caller data.
            String payload = snapshot(shopId, envelope);
            executor.execute(() -> send(payload));
        } catch (RejectedExecutionException ex) {
            warnDropped("queue full or publisher closed");
        } catch (Exception ex) {
            warnDropped("envelope serialization failed");
        }
    }

    private String snapshot(int shopId, Map<String, Object> envelope) throws Exception {
        Object seq = envelope.get("event_seq");
        KdsCrossInstanceEventMessage message = new KdsCrossInstanceEventMessage(getInstanceId(), shopId,
                seq instanceof Number ? ((Number) seq).longValue() : null,
                (String) envelope.get("event_id"), objectMapper.writeValueAsString(envelope), System.currentTimeMillis());
        return objectMapper.writeValueAsString(message);
    }

    private boolean inCooldown() {
        return coolingDown && monotonicClock.getAsLong() - retryAtNanos < 0;
    }

    private void send(String payload) {
        if (closed || inCooldown()) return;
        try {
            redisTemplate.convertAndSend(KdsRedisEventBus.REDIS_CHANNEL, payload);
            coolingDown = false;
        } catch (Exception ex) {
            retryAtNanos = monotonicClock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(publishCooldownMs);
            coolingDown = true;
            warnDropped("Redis publish failed; cooldown started");
        }
    }

    private synchronized void warnDropped(String reason) {
        long now = monotonicClock.getAsLong();
        if (!warningEmitted || now - nextWarningNanos >= 0) {
            warningEmitted = true;
            nextWarningNanos = now + WARNING_INTERVAL_NANOS;
            // Never log envelope contents, Redis exception details or credentials.
            log.warn("[kds/bus] Realtime hint dropped ({}); recover through DB event cursor", reason);
        }
    }

    @PreDestroy
    public synchronized void destroy() {
        closed = true;
        ThreadPoolExecutor executor = publishExecutor;
        if (executor != null) executor.shutdownNow();
        // Subscriber, template and connection factory are separate Spring-owned beans.
    }
}
