package ai.prahari.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class LiveEventsTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final LiveEvents live = new LiveEvents(meters, Duration.ofMillis(200));
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        live.stop();
    }

    @Test
    void stalledSubscriberDoesNotBlockPublish() throws Exception {
        UUID tenant = UUID.randomUUID();
        live.subscribe(tenant, new StalledEmitter(release));
        Recording healthy = new Recording();
        live.subscribe(tenant, healthy);

        long start = System.nanoTime();
        for (int i = 0; i < 1_000; i++) {
            live.publish(tenant, entry(tenant));
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(elapsedMs).as("publish must only enqueue").isLessThan(500);
        assertThat(meters.counter("prahari_live_events_dropped_total").count())
                .as("the stalled subscriber's queue overflows and is counted").isPositive();
        healthy.awaitRequests(1);
    }

    @Test
    void eventsStayWithinTheirTenant() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Recording forA = new Recording();
        Recording forB = new Recording();
        live.subscribe(a, forA);
        live.subscribe(b, forB);

        live.publish(a, entry(a));

        forA.awaitRequests(1);
        Thread.sleep(100);
        assertThat(forB.requests()).isEmpty();
    }

    @Test
    void payloadCarriesNoContentOrKeyIdentifiers() throws Exception {
        UUID tenant = UUID.randomUUID();
        Recording sub = new Recording();
        live.subscribe(tenant, sub);

        live.publish(tenant, entry(tenant));

        sub.awaitRequests(1);
        assertThat(sub.requests().getFirst()).isInstanceOf(LiveEvent.class);
        List<String> fields = Arrays.stream(LiveEvent.class.getRecordComponents()).map(RecordComponent::getName).toList();
        assertThat(fields).doesNotContain("promptRedacted", "responseRedacted", "apiKeyId", "keyPrefix", "tenantId");
    }

    @Test
    void sendsTheFirstEventOnTheCallingThread() {
        // The headers must be committed before a second thread writes to the response.
        Recording sub = new Recording();
        live.subscribe(UUID.randomUUID(), sub);
        assertThat(sub.firstSender).isSameAs(Thread.currentThread());
    }

    @Test
    void capsStreamsPerTenant() {
        UUID tenant = UUID.randomUUID();
        for (int i = 0; i < LiveEvents.MAX_PER_TENANT; i++) {
            live.subscribe(tenant, new Recording());
        }
        assertThatThrownBy(() -> live.subscribe(tenant, new Recording()))
                .isInstanceOfSatisfying(TooManySubscribersException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        // Another tenant is unaffected.
        live.subscribe(UUID.randomUUID(), new Recording());
    }

    @Test
    void sendsHeartbeatsAndDropsDeadConnections() throws Exception {
        UUID tenant = UUID.randomUUID();
        Recording sub = new Recording();
        live.subscribe(tenant, sub);
        sub.awaitSends(2); // "ready" plus at least one heartbeat at the 200 ms test interval

        sub.failNextSend = true;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (live.subscriberCount(tenant) > 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(live.subscriberCount(tenant)).isZero();
    }

    @Test
    void stopEndsEveryStream() {
        UUID tenant = UUID.randomUUID();
        live.subscribe(tenant, new Recording());
        live.subscribe(tenant, new Recording());

        live.stop();

        assertThat(live.subscriberCount(tenant)).isZero();
        assertThat(live.getPhase()).as("must stop before graceful shutdown waits for async requests")
                .isGreaterThan(org.springframework.context.SmartLifecycle.DEFAULT_PHASE - 1024);
    }

    private static RequestLogEntry entry(UUID tenant) {
        return new RequestLogEntry(UUID.randomUUID(), tenant, UUID.randomUUID(), "pk_live_abcd", "req_1",
                "prahari/fast", "simulated-primary", "sim-primary", "success", 200, null, "miss", null, 10, 20,
                BigDecimal.ONE, BigDecimal.ZERO, Map.of(), List.of(), Map.of(), 12, false,
                "prompt with [AADHAAR_1]", "secret response", null, 0, Instant.now());
    }

    /** Records what the gateway sends; optionally fails, like a closed browser tab. */
    static class Recording extends SseEmitter {
        final List<Object> sent = new CopyOnWriteArrayList<>();
        final java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();
        volatile boolean failNextSend;
        volatile Thread firstSender;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (failNextSend) {
                throw new IOException("Broken pipe");
            }
            if (sends.getAndIncrement() == 0) {
                firstSender = Thread.currentThread();
            }
            builder.build().forEach(d -> sent.add(d.getData()));
        }

        List<Object> requests() {
            return sent.stream().filter(LiveEvent.class::isInstance).toList();
        }

        void awaitRequests(int n) throws InterruptedException {
            await(() -> requests().size() >= n);
        }

        void awaitSends(int n) throws InterruptedException {
            await(() -> sends.get() >= n);
        }

        private static void await(java.util.function.BooleanSupplier done) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!done.getAsBoolean()) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("timed out");
                }
                Thread.sleep(10);
            }
        }
    }

    /** A browser that stopped reading after the first event: every later write blocks until the test ends. */
    static class StalledEmitter extends SseEmitter {
        private final CountDownLatch release;
        private boolean ready;

        StalledEmitter(CountDownLatch release) {
            this.release = release;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (!ready) {
                ready = true;
                return;
            }
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
    }
}
