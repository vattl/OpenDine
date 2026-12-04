package com.lanf.kds.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.kds.KdsScreenTag;
import com.lanf.kds.service.KdsPushService;
import com.lanf.realtime.KdsWebSocketHub;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KdsRedisEventBusLifecycleTest {
    // Deliberately compiles against the old implementation so RED is a behavior failure.
    private static class TestBus extends KdsRedisEventBus {
        final RedisMessageListenerContainer candidate;
        int creations;
        TestBus(RedisMessageListenerContainer candidate) { this.candidate = candidate; }
        protected RedisMessageListenerContainer createListenerContainer() {
            creations++;
            return candidate;
        }
    }

    private ApplicationContextRunner context(TestBus bus, RedisConnectionFactory factory,
                                             StringRedisTemplate template, ObjectMapper mapper) {
        return new ApplicationContextRunner()
                .withBean(KdsRedisEventBus.class, () -> bus)
                .withBean(RedisConnectionFactory.class, () -> factory)
                .withBean(StringRedisTemplate.class, () -> template)
                .withBean(ObjectMapper.class, () -> mapper);
    }

    private RedisConnectionFactory unavailableFactory() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenThrow(new IllegalStateException("test subscription unavailable"));
        return factory;
    }

    @Test
    void disabledPropertySkipsConstructionRedisAndSerialization() {
        TestBus bus = new TestBus(mock(RedisMessageListenerContainer.class));
        RedisConnectionFactory factory = unavailableFactory();
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ObjectMapper mapper = mock(ObjectMapper.class);
        context(bus, factory, template, mapper)
                .withPropertyValues("kds.event-bus.redis-enabled=false")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    clearInvocations(factory, template, mapper);
                    bus.init();
                    bus.publish(1, Collections.singletonMap("event_seq", 1L));
                    bus.destroy();
                    assertEquals(0, bus.creations);
                    verifyNoInteractions(factory, template, mapper, bus.candidate);
                });
    }

    @Test
    void enabledByDefaultConfiguresOneContainerAndDestroysItOnce() throws Exception {
        RedisMessageListenerContainer candidate = mock(RedisMessageListenerContainer.class);
        TestBus bus = new TestBus(candidate);
        RedisConnectionFactory factory = unavailableFactory();
        context(bus, factory, mock(StringRedisTemplate.class), new ObjectMapper()).run(ctx -> {
            assertNull(ctx.getStartupFailure());
            bus.init();
            assertEquals(1, bus.creations, "enabled mode must construct exactly one owned container");
            verify(candidate).setConnectionFactory(factory);
            verify(candidate).addMessageListener(eq(bus), eq(new ChannelTopic(KdsRedisEventBus.REDIS_CHANNEL)));
            verify(candidate).afterPropertiesSet();
            verify(candidate).start();
            bus.destroy();
            bus.destroy();
            verify(candidate).destroy();
            verify(candidate, never()).stop();
        });
        verify(candidate).destroy();
    }

    @Test
    void synchronousStartFailureDestroysPartialCandidateWithoutRetainingIt() throws Exception {
        RedisMessageListenerContainer candidate = mock(RedisMessageListenerContainer.class);
        doThrow(new IllegalStateException("test rejected subscription executor")).when(candidate).start();
        TestBus bus = new TestBus(candidate);
        context(bus, unavailableFactory(), mock(StringRedisTemplate.class), new ObjectMapper()).run(ctx -> {
            assertNull(ctx.getStartupFailure());
            verify(candidate).destroy();
            assertNull(ReflectionTestUtils.getField(bus, "listenerContainer"),
                    "failed candidate must not be retained");
            bus.destroy();
            verify(candidate).destroy();
        });
    }

    @Test
    void setupFailureAlsoDestroysCandidate() throws Exception {
        RedisMessageListenerContainer candidate = mock(RedisMessageListenerContainer.class);
        doThrow(new IllegalStateException("test initialization failure")).when(candidate).afterPropertiesSet();
        TestBus bus = new TestBus(candidate);
        context(bus, unavailableFactory(), mock(StringRedisTemplate.class), new ObjectMapper()).run(ctx -> {
            assertNull(ctx.getStartupFailure());
            verify(candidate).destroy();
            verify(candidate, never()).start();
            assertNull(ReflectionTestUtils.getField(bus, "listenerContainer"));
        });
    }

    @Test
    void noConnectionFactoryAndRepeatedShutdownAreSafe() {
        TestBus bus = new TestBus(mock(RedisMessageListenerContainer.class));
        bus.init();
        bus.destroy();
        bus.destroy();
        assertEquals(0, bus.creations);
        verifyNoInteractions(bus.candidate);
    }

    @Test
    void disabledBusStillAllowsCommittedLocalHubBroadcast() {
        TestBus bus = new TestBus(mock(RedisMessageListenerContainer.class));
        RedisConnectionFactory factory = unavailableFactory();
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        context(bus, factory, template, new ObjectMapper())
                .withPropertyValues("kds.event-bus.redis-enabled=false").run(ctx -> {
                    KdsPushService push = new KdsPushService();
                    KdsWebSocketHub hub = mock(KdsWebSocketHub.class);
                    ReflectionTestUtils.setField(push, "hub", hub);
                    ReflectionTestUtils.setField(push, "eventBus", bus);
                    ReflectionTestUtils.setField(push, "objectMapper", new ObjectMapper());
                    clearInvocations(factory, template);
                    push.broadcastV2Envelope(7, Collections.singletonMap("event_seq", 100L));
                    verify(hub, times(KdsScreenTag.allBroadcastTags().size()))
                            .broadcastV2(eq(7), anyString(), anyString());
                    verifyNoInteractions(factory, template);
                });
    }

    @Test
    void enabledRealContainerRecoversAfterInitialConnectionFailure() throws Exception {
        RedisMessageListenerContainer candidate = new RedisMessageListenerContainer();
        candidate.setRecoveryInterval(10);
        TestBus bus = new TestBus(candidate);
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        CountDownLatch subscribed = new CountDownLatch(1);
        // Mockito expands varargs; observe the actual subscribe invocation without array matching.
        RedisConnection connection = mock(RedisConnection.class, call -> {
            if ("subscribe".equals(call.getMethod().getName())) subscribed.countDown();
            return RETURNS_DEFAULTS.answer(call);
        });
        AtomicInteger attempts = new AtomicInteger();
        when(factory.getConnection()).thenAnswer(call -> {
            if (attempts.incrementAndGet() == 1) {
                throw new RedisConnectionFailureException("test transient unavailable");
            }
            return connection;
        });
        ReflectionTestUtils.setField(bus, "connectionFactory", factory);
        try {
            bus.init();
            assertTrue(subscribed.await(3, TimeUnit.SECONDS), "enabled Redis transport must recover");
            assertTrue(attempts.get() >= 2);
            assertSame(candidate, ReflectionTestUtils.getField(bus, "listenerContainer"));
            assertTrue(candidate.isRunning());
        } finally {
            bus.destroy();
            // Also protects RED runs where the pre-seam implementation owns another container.
            candidate.destroy();
        }
        assertFalse(candidate.isRunning());
        assertFalse(candidate.isActive());
    }
}
