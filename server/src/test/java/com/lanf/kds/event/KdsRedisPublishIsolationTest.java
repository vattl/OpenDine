package com.lanf.kds.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.LongSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KdsRedisPublishIsolationTest {
    @Configuration
    @ComponentScan(basePackageClasses=KdsCrossInstanceEventBus.class, useDefaultFilters=false,
        includeFilters=@ComponentScan.Filter(type=FilterType.REGEX, pattern="com\\.lanf\\.kds\\.event\\.(KdsRedisEventBus|BoundedRedisKdsEventBus)"))
    static class BusConfig {}
    static class Fixture implements AutoCloseable {
        final AnnotationConfigApplicationContext context=new AnnotationConfigApplicationContext();
        final KdsCrossInstanceEventBus bus;
        final AtomicLong clock=new AtomicLong(TimeUnit.SECONDS.toNanos(100));
        Fixture(StringRedisTemplate redis) { this(redis,Collections.emptyMap()); }
        Fixture(StringRedisTemplate redis,Map<String,Object> properties) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test",properties));
            context.registerBean(ObjectMapper.class,(java.util.function.Supplier<ObjectMapper>)ObjectMapper::new);
            context.registerBean(StringRedisTemplate.class,()->redis);
            context.registerBean(com.lanf.realtime.KdsWebSocketHub.class,()->mock(com.lanf.realtime.KdsWebSocketHub.class));
            context.register(com.lanf.kds.service.KdsPushService.class,BusConfig.class);
            try { context.refresh(); } catch(RuntimeException ex) { context.close(); throw ex; }
            bus=context.getBean(KdsCrossInstanceEventBus.class); clearInvocations(redis);
            assertSame(bus,ReflectionTestUtils.getField(context.getBean(com.lanf.kds.service.KdsPushService.class),"eventBus"));
            if(org.springframework.util.ReflectionUtils.findField(bus.getClass(),"monotonicClock")!=null)
                ReflectionTestUtils.setField(bus,"monotonicClock",(LongSupplier)clock::get);
        }
        void barrier() throws Exception {
            if(org.springframework.util.ReflectionUtils.findField(bus.getClass(),"publishExecutor")!=null)
                ((ExecutorService)ReflectionTestUtils.getField(bus,"publishExecutor")).submit(()->{}).get(2,TimeUnit.SECONDS);
        }
        public void close() { context.close(); }
    }
    private Map<String,Object> event(long seq) {
        Map<String,Object> e=new HashMap<>(); e.put("event_seq",seq); e.put("event_id","event-"+seq); return e;
    }
    private void returned(Future<?> caller) throws Exception {
        try { caller.get(1,TimeUnit.SECONDS); }
        catch(TimeoutException ex) { fail("Redis network stall must not hold business caller"); }
    }
    @Test
    void springSelectedPublisherReturnsWhileRedisIsHeld() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicReference<Thread> worker=new AtomicReference<>(); StringRedisTemplate redis=mock(StringRedisTemplate.class);
        doAnswer(call->{ worker.set(Thread.currentThread()); entered.countDown(); release.await(); return null; })
            .when(redis).convertAndSend(anyString(),anyString());
        ExecutorService callers=Executors.newSingleThreadExecutor();
        try(Fixture f=new Fixture(redis)) {
            try {
                Future<?> caller=callers.submit(()->f.context.getBean(com.lanf.kds.service.KdsPushService.class).broadcastV2Envelope(7,event(1)));
                assertTrue(entered.await(2,TimeUnit.SECONDS)); returned(caller);
                verify(f.context.getBean(com.lanf.realtime.KdsWebSocketHub.class),times(com.lanf.kds.KdsScreenTag.allBroadcastTags().size())).broadcastV2(eq(7),anyString(),anyString());
                assertTrue(worker.get().isDaemon()); assertTrue(worker.get().getName().startsWith("kds-redis-publish-"));
                assertEquals(f.context.getBean(KdsRedisEventBus.class).getInstanceId(),f.bus.getInstanceId());
            } finally { release.countDown(); }
        } finally { release.countDown(); callers.shutdownNow(); }
    }
    @Test
    void failureCooldownSuppressesAttemptsAndRecoversWithNextEvent() throws Exception {
        AtomicInteger calls=new AtomicInteger(); CountDownLatch failed=new CountDownLatch(1),recovered=new CountDownLatch(1);
        StringRedisTemplate redis=mock(StringRedisTemplate.class);
        doAnswer(call->{ if(calls.incrementAndGet()==1) { failed.countDown(); throw new IllegalStateException("synthetic unavailable"); }
            recovered.countDown(); return null; }).when(redis).convertAndSend(anyString(),anyString());
        try(Fixture f=new Fixture(redis)) {
            f.bus.publish(1,event(1)); assertTrue(failed.await(2,TimeUnit.SECONDS)); f.barrier();
            for(int i=0;i<20;i++) f.bus.publish(1,event(i+2)); f.barrier();
            assertEquals(1,calls.get(),"persistent failure must not attempt once per event");
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(5)); f.bus.publish(1,event(100));
            assertTrue(recovered.await(2,TimeUnit.SECONDS)); assertEquals(2,calls.get());
        }
    }
    @Test
    void boundedQueueRejectsWithoutCallerIoAndFreezesNestedEnvelope() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),delivered=new CountDownLatch(3);
        List<String> payloads=new CopyOnWriteArrayList<>(); Set<Thread> threads=ConcurrentHashMap.newKeySet();
        AtomicInteger active=new AtomicInteger(),max=new AtomicInteger(); StringRedisTemplate redis=mock(StringRedisTemplate.class);
        doAnswer(call->{ int a=active.incrementAndGet(); max.accumulateAndGet(a,Math::max); threads.add(Thread.currentThread());
            try { if(payloads.isEmpty()) { entered.countDown(); release.await(); }
                payloads.add(call.getArgument(1)); delivered.countDown(); return null; } finally { active.decrementAndGet(); }
        }).when(redis).convertAndSend(anyString(),anyString());
        ExecutorService callers=Executors.newSingleThreadExecutor();
        try(Fixture f=new Fixture(redis,Collections.singletonMap("kds.event-bus.publish-queue-capacity",2))) {
            try {
                Future<?> first=callers.submit(()->f.bus.publish(1,event(1))); assertTrue(entered.await(2,TimeUnit.SECONDS)); returned(first);
                Map<String,Object> nested=new HashMap<>(); nested.put("value","original");
                Map<String,Object> queued=event(2); queued.put("payload",nested); f.bus.publish(1,queued); nested.put("value","mutated");
                f.bus.publish(1,event(3)); returned(callers.submit(()->f.bus.publish(1,event(4))));
                ThreadPoolExecutor executor=(ThreadPoolExecutor)ReflectionTestUtils.getField(f.bus,"publishExecutor");
                assertEquals(2,executor.getQueue().size()); assertEquals(0,executor.getQueue().remainingCapacity());
                release.countDown(); assertTrue(delivered.await(2,TimeUnit.SECONDS)); f.barrier();
                assertEquals(3,payloads.size()); assertEquals(1,max.get()); assertEquals(1,threads.size());
                ObjectMapper mapper=new ObjectMapper();
                assertEquals(1,mapper.readTree(payloads.get(0)).get("eventSeq").asLong());
                assertEquals(2,mapper.readTree(payloads.get(1)).get("eventSeq").asLong());
                assertTrue(mapper.readTree(payloads.get(1)).get("envelopeJson").asText().contains("original"));
                assertFalse(payloads.get(1).contains("mutated")); assertEquals(3,mapper.readTree(payloads.get(2)).get("eventSeq").asLong());
            } finally { release.countDown(); }
        } finally { release.countDown(); callers.shutdownNow(); }
    }
    @Test
    void shutdownPreventsPublishingOrRecreation() throws Exception {
        StringRedisTemplate redis=mock(StringRedisTemplate.class); Fixture f=new Fixture(redis); f.close();
        java.lang.reflect.Method init=f.bus.getClass().getMethod("init"); init.invoke(f.bus);
        f.bus.publish(1,event(1)); verifyNoInteractions(redis);
    }
    @Test
    void invalidBoundsFailStartup() {
        for(String key:Arrays.asList("kds.event-bus.publish-queue-capacity","kds.event-bus.publish-cooldown-ms")) {
            for(int value:new int[]{0,65537}) {
                assertThrows(org.springframework.beans.BeansException.class,()->{
                    try(Fixture f=new Fixture(mock(StringRedisTemplate.class),Collections.singletonMap(key,value))) {}
                },key+"="+value);
            }
        }
    }
}
