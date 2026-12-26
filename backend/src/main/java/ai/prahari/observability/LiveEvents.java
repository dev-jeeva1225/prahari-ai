package ai.prahari.observability;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Pushes request summaries to open dashboards over server-sent events, per tenant.
 *
 * <p>{@link #publish} never touches the network. It offers a content-free {@link LiveEvent} to
 * each subscriber's small bounded queue and returns. One virtual thread per subscriber does the
 * blocking write (all but the first event, see {@link #subscribe}), so a slow or stalled browser delays only its own feed. When a subscriber's
 * queue is full, the event is dropped for that subscriber and counted. A comment line every
 * {@link #HEARTBEAT} detects dead connections. Each tenant may hold at most
 * {@link #MAX_PER_TENANT} streams; beyond that {@link #subscribe} answers 429.
 */
@Component
public class LiveEvents implements SmartLifecycle {

    static final int MAX_PER_TENANT = 20;
    static final int QUEUE_CAPACITY = 64;
    static final Duration HEARTBEAT = Duration.ofSeconds(25);
    /** Browsers reconnect automatically; a bounded lifetime frees connections held by forgotten tabs. */
    static final long TIMEOUT_MS = Duration.ofMinutes(10).toMillis();

    private final Map<UUID, Set<Subscriber>> subscribers = new ConcurrentHashMap<>();
    private final Counter dropped;
    private final Duration heartbeat;
    private volatile boolean running;

    @Autowired
    public LiveEvents(MeterRegistry meters) {
        this(meters, HEARTBEAT);
    }

    LiveEvents(MeterRegistry meters, Duration heartbeat) {
        this.heartbeat = heartbeat;
        this.dropped = meters.counter("prahari_live_events_dropped_total");
        meters.gauge("prahari_live_subscribers", subscribers,
                m -> m.values().stream().mapToInt(Set::size).sum());
    }

    /** @throws TooManySubscribersException when the tenant already has {@value #MAX_PER_TENANT} streams */
    public SseEmitter subscribe(UUID tenantId) {
        return subscribe(tenantId, new SseEmitter(TIMEOUT_MS));
    }

    SseEmitter subscribe(UUID tenantId, SseEmitter emitter) {
        Set<Subscriber> set = subscribers.computeIfAbsent(tenantId, k -> ConcurrentHashMap.newKeySet());
        Subscriber sub = new Subscriber(emitter, set, heartbeat);
        synchronized (set) {
            if (set.size() >= MAX_PER_TENANT) {
                throw new TooManySubscribersException(MAX_PER_TENANT);
            }
            set.add(sub);
        }
        emitter.onCompletion(sub::close);
        emitter.onTimeout(sub::close);
        emitter.onError(e -> sub.close());
        try {
            // Send the first event here, before the writer thread starts. Spring writes it on the request
            // thread, which commits the headers. Otherwise the writer thread could commit them while
            // Spring Security still adds its own, and Tomcat's header list is not thread-safe.
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            sub.close();
            throw new UncheckedIOException(e);
        }
        sub.start(tenantId);
        return emitter;
    }

    /** Never blocks: queues a content-free summary for each of the tenant's open dashboards. */
    public void publish(UUID tenantId, RequestLogEntry entry) {
        Set<Subscriber> set = subscribers.get(tenantId);
        if (set == null || set.isEmpty()) {
            return;
        }
        LiveEvent event = LiveEvent.of(entry);
        for (Subscriber sub : set) {
            if (!sub.queue.offer(event)) {
                dropped.increment();
            }
        }
    }

    int subscriberCount(UUID tenantId) {
        Set<Subscriber> set = subscribers.get(tenantId);
        return set == null ? 0 : set.size();
    }

    @Override
    public void start() {
        running = true;
    }

    /** Ends every open stream, so open dashboards do not hold up graceful shutdown. */
    @Override
    public void stop() {
        running = false;
        subscribers.values().forEach(set -> set.forEach(Subscriber::complete));
        subscribers.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * Stops before the web server's graceful-shutdown phase (DEFAULT_PHASE - 1024), which would
     * otherwise wait for these long-lived async requests.
     */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE;
    }

    private static final class Subscriber {
        final SseEmitter emitter;
        final BlockingQueue<LiveEvent> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        final Set<Subscriber> owner;
        final Duration heartbeat;
        volatile boolean open = true;
        volatile Thread thread;

        Subscriber(SseEmitter emitter, Set<Subscriber> owner, Duration heartbeat) {
            this.emitter = emitter;
            this.owner = owner;
            this.heartbeat = heartbeat;
        }

        void start(UUID tenantId) {
            thread = Thread.ofVirtual().name("live-events-" + tenantId).start(this::run);
        }

        private void run() {
            try {
                while (open) {
                    LiveEvent next = queue.poll(heartbeat.toMillis(), TimeUnit.MILLISECONDS);
                    if (!open) {
                        return;
                    }
                    if (next == null) {
                        emitter.send(SseEmitter.event().comment("keep-alive"));
                    } else {
                        emitter.send(SseEmitter.event().name("request").data(next, MediaType.APPLICATION_JSON));
                    }
                }
            } catch (IOException | IllegalStateException e) {
                close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                close();
            }
        }

        void close() {
            open = false;
            owner.remove(this);
            Thread t = thread;
            if (t != null && t != Thread.currentThread()) {
                t.interrupt();
            }
        }

        void complete() {
            close();
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // already completed, or the connection is gone
            }
        }
    }
}
