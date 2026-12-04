package com.lanf.kds.event;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.kds.KdsScreenTag;
import com.lanf.realtime.KdsWebSocketHub;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Supplemental integration/preservation checks; the behavior-changing RED suite is unchanged. */
class KdsRedisPublishWiringTest {
    @Test
    void disabledPrimaryStillAllowsLocalCommittedHubBroadcast() {
        StringRedisTemplate redis=mock(StringRedisTemplate.class);
        try(KdsRedisPublishIsolationTest.Fixture f=new KdsRedisPublishIsolationTest.Fixture(redis,
                Collections.singletonMap("kds.event-bus.redis-enabled",false))) {
            f.context.getBean(com.lanf.kds.service.KdsPushService.class)
                .broadcastV2Envelope(7,Collections.singletonMap("event_seq",1L));
            verify(f.context.getBean(KdsWebSocketHub.class),times(KdsScreenTag.allBroadcastTags().size()))
                .broadcastV2(eq(7),anyString(),anyString());
            assertNull(ReflectionTestUtils.getField(f.bus,"publishExecutor")); verifyNoInteractions(redis);
        }
    }
    @Test
    void disabledPrimaryCreatesNoExecutorAndDoesNoSerializationOrRedisIo() {
        ObjectMapper mapper=mock(ObjectMapper.class); StringRedisTemplate redis=mock(StringRedisTemplate.class);
        try(AnnotationConfigApplicationContext context=new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("disabled",
                Collections.singletonMap("kds.event-bus.redis-enabled",false)));
            context.registerBean(ObjectMapper.class,()->mapper); context.registerBean(StringRedisTemplate.class,()->redis);
            context.register(KdsRedisPublishIsolationTest.BusConfig.class); context.refresh();
            KdsCrossInstanceEventBus bus=context.getBean(KdsCrossInstanceEventBus.class);
            clearInvocations(mapper,redis); bus.publish(1,Collections.singletonMap("event_seq",1L));
            assertNull(ReflectionTestUtils.getField(bus,"publishExecutor")); verifyNoInteractions(mapper,redis);
        }
    }
    @Test
    void primaryDelegatesRemoteListenerAndIdentityToExistingSubscriber() throws Exception {
        try(KdsRedisPublishIsolationTest.Fixture f=new KdsRedisPublishIsolationTest.Fixture(mock(StringRedisTemplate.class))) {
            assertEquals("BoundedRedisKdsEventBus",f.bus.getClass().getSimpleName());
            KdsRedisEventBus subscriber=f.context.getBean(KdsRedisEventBus.class);
            ObjectMapper mapper=f.context.getBean(ObjectMapper.class);
            KdsCrossInstanceEventMessage remote=new KdsCrossInstanceEventMessage("other",7,99L,"event99","{}",1L);
            subscriber.onMessage(new DefaultMessage(new byte[0],mapper.writeValueAsBytes(remote)),null);
            subscriber.onMessage(new DefaultMessage(new byte[0],mapper.writeValueAsBytes(remote)),null);
            verify(f.context.getBean(KdsWebSocketHub.class),times(KdsScreenTag.allBroadcastTags().size()))
                .broadcastV2(eq(7),anyString(),eq("{}"));
            remote.setOriginInstanceId(f.bus.getInstanceId()); remote.setEventSeq(100L);
            subscriber.onMessage(new DefaultMessage(new byte[0],mapper.writeValueAsBytes(remote)),null);
            verify(f.context.getBean(KdsWebSocketHub.class),times(KdsScreenTag.allBroadcastTags().size()))
                .broadcastV2(eq(7),anyString(),eq("{}"));
        }
    }
    @Test
    void persistentFailureAndSerializationFailuresEmitBoundedSanitizedWarnings() throws Exception {
        Logger logger=(Logger)LoggerFactory.getLogger(BoundedRedisKdsEventBus.class);
        ListAppender<ILoggingEvent> appender=new ListAppender<>(); appender.start(); logger.addAppender(appender);
        StringRedisTemplate redis=mock(StringRedisTemplate.class);
        doThrow(new IllegalStateException("sensitive-redis-details")).when(redis).convertAndSend(anyString(),anyString());
        try(KdsRedisPublishIsolationTest.Fixture f=new KdsRedisPublishIsolationTest.Fixture(redis)) {
            f.bus.publish(1,Collections.singletonMap("event_seq",1L)); f.barrier();
            for(int i=0;i<50;i++) f.bus.publish(1,Collections.singletonMap("event_seq",2L)); f.barrier();
            assertEquals(1,appender.list.size()); verify(redis,times(1)).convertAndSend(anyString(),anyString());
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(30));
            for(int i=0;i<20;i++) f.bus.publish(1,Collections.singletonMap("payload",new Object()));
            assertEquals(2,appender.list.size());
            for(ILoggingEvent entry:appender.list) {
                assertFalse(entry.getFormattedMessage().contains("sensitive-redis-details"));
                assertFalse(entry.getFormattedMessage().contains("event_seq"));
            }
        } finally { logger.detachAppender(appender); appender.stop(); }
    }
    @Test
    void shutdownDropsQueuedHintsWithoutReplacingInterruptIgnoringWorker() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);
        StringRedisTemplate redis=mock(StringRedisTemplate.class);
        doAnswer(call->{ entered.countDown();
            try { while(true) { try { release.await(); break; } catch(InterruptedException ignored) {} } return null; }
            finally { finished.countDown(); }
        }).when(redis).convertAndSend(anyString(),anyString());
        KdsRedisPublishIsolationTest.Fixture f=new KdsRedisPublishIsolationTest.Fixture(redis);
        try {
            f.bus.publish(1,Collections.singletonMap("event_seq",1L)); assertTrue(entered.await(2,TimeUnit.SECONDS));
            f.bus.publish(1,Collections.singletonMap("event_seq",2L));
            ThreadPoolExecutor executor=(ThreadPoolExecutor)ReflectionTestUtils.getField(f.bus,"publishExecutor");
            f.close(); assertTrue(executor.isShutdown()); assertEquals(0,executor.getQueue().size());
            ((BoundedRedisKdsEventBus)f.bus).init(); f.bus.publish(1,Collections.singletonMap("event_seq",3L));
            assertSame(executor,ReflectionTestUtils.getField(f.bus,"publishExecutor"));
            verify(redis,times(1)).convertAndSend(anyString(),anyString());
            release.countDown(); assertTrue(finished.await(2,TimeUnit.SECONDS)); assertTrue(executor.awaitTermination(2,TimeUnit.SECONDS));
        } finally { release.countDown(); f.close(); }
    }
}
