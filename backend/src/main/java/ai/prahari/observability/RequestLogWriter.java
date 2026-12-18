package ai.prahari.observability;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes request logs off the request path. Entries go into a bounded in-memory queue and a
 * background virtual thread inserts them in batches. If the queue is full, entries are dropped
 * and counted rather than slowing the gateway down.
 *
 * <p>Shutdown order matters: this bean stops <em>after</em> the web server, so requests that
 * finish during graceful shutdown are still written. The worker is never interrupted mid-insert;
 * it notices {@code running == false} within one poll interval, then the queue is drained.
 *
 * <p>A batch that the database rejects is retried row by row, so one bad row cannot take others
 * with it. Rows that still fail are counted. Error logs never include row values: the batch
 * holds redacted prompt and response text.
 *
 * <p>Trade-off: logs still in the queue are lost if the process crashes (documented in ADR).
 */
@Component
public class RequestLogWriter implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RequestLogWriter.class);
    private static final int BATCH = 200;
    private static final long POLL_MS = 500;
    private static final String INSERT = """
            INSERT INTO request_logs (id, tenant_id, api_key_id, request_id, model_alias, provider, model, status,
                http_status, error_code, cache_outcome, similarity, prompt_tokens, completion_tokens, cost_inr,
                saved_inr, redaction_counts, fallback_chain, stage_timings, latency_ms, streamed,
                prompt_redacted, response_redacted, output_guard_action, output_guard_hits, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)""";

    private final BlockingQueue<RequestLogEntry> queue = new ArrayBlockingQueue<>(10_000);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Counter dropped;
    private final Counter failed;
    /** Entries accepted but not yet written: queued plus any batch the worker is inserting. */
    private final AtomicInteger unwritten = new AtomicInteger();
    private volatile boolean running;
    private Thread worker;

    public RequestLogWriter(JdbcTemplate jdbc, ObjectMapper mapper, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.dropped = meters.counter("prahari_request_logs_dropped_total");
        this.failed = meters.counter("prahari_request_logs_failed_total");
        meters.gauge("prahari_request_log_queue_size", queue, BlockingQueue::size);
    }

    public void submit(RequestLogEntry entry) {
        unwritten.incrementAndGet();
        if (!queue.offer(entry)) {
            unwritten.decrementAndGet();
            dropped.increment();
        }
    }

    @Override
    public void start() {
        running = true;
        worker = Thread.ofVirtual().name("request-log-writer").start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        if (worker != null) {
            try {
                // No interrupt: interrupting a virtual thread in socket I/O closes the JDBC socket
                // and loses the batch being inserted. The loop exits within one poll interval.
                worker.join(POLL_MS + 10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        drainAll();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * Stops after the web server (graceful shutdown is DEFAULT_PHASE - 1024, the server itself
     * DEFAULT_PHASE - 2048) and starts before it, so no finished request finds the writer gone.
     */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 4096;
    }

    private void loop() {
        List<RequestLogEntry> batch = new ArrayList<>(BATCH);
        while (running) {
            try {
                RequestLogEntry first = queue.poll(POLL_MS, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, BATCH - 1);
                writeSafely(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                unwritten.addAndGet(-batch.size());
                batch.clear();
            }
        }
    }

    /**
     * Writes everything currently queued and waits (up to 5 s) for a batch the worker is already
     * inserting, so every entry submitted before the call is in the database when it returns.
     * Used on shutdown and by tests to make logs visible synchronously.
     */
    public void drainAll() {
        List<RequestLogEntry> batch = new ArrayList<>(BATCH);
        while (queue.drainTo(batch, BATCH) > 0) {
            try {
                writeSafely(batch);
            } finally {
                unwritten.addAndGet(-batch.size());
                batch.clear();
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (unwritten.get() > 0 && System.nanoTime() < deadline) {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Inserts the batch; if the database rejects it, retries each row alone and counts failures. */
    void writeSafely(List<RequestLogEntry> batch) {
        try {
            write(batch);
            return;
        } catch (RuntimeException e) {
            log.warn("Request log batch of {} failed ({}), retrying row by row", batch.size(), describe(e));
        }
        int lost = 0;
        RuntimeException last = null;
        for (RequestLogEntry entry : batch) {
            try {
                write(List.of(entry));
            } catch (RuntimeException e) {
                lost++;
                last = e;
            }
        }
        if (lost > 0) {
            failed.increment(lost);
            log.error("Dropped {} of {} request log entries ({})", lost, batch.size(), describe(last));
        }
    }

    private void write(List<RequestLogEntry> batch) {
        jdbc.batchUpdate(INSERT, batch, batch.size(), (ps, e) -> {
            ps.setObject(1, e.id());
            ps.setObject(2, e.tenantId());
            ps.setObject(3, e.apiKeyId());
            ps.setString(4, clean(e.requestId()));
            ps.setString(5, clean(e.modelAlias()));
            ps.setString(6, clean(e.provider()));
            ps.setString(7, clean(e.model()));
            ps.setString(8, clean(e.status()));
            ps.setInt(9, e.httpStatus());
            ps.setString(10, clean(e.errorCode()));
            ps.setString(11, clean(e.cacheOutcome()));
            ps.setObject(12, e.similarity());
            ps.setInt(13, e.promptTokens());
            ps.setInt(14, e.completionTokens());
            ps.setBigDecimal(15, e.costInr());
            ps.setBigDecimal(16, e.savedInr());
            ps.setString(17, json(e.redactionCounts()));
            ps.setString(18, json(e.fallbackChain()));
            ps.setString(19, json(e.stageTimings()));
            ps.setInt(20, (int) Math.min(Integer.MAX_VALUE, e.latencyMs()));
            ps.setBoolean(21, e.streamed());
            ps.setString(22, clean(e.promptRedacted()));
            ps.setString(23, clean(e.responseRedacted()));
            ps.setString(24, e.outputGuardAction());
            ps.setInt(25, e.outputGuardHits());
            ps.setObject(26, OffsetDateTime.ofInstant(e.createdAt(), ZoneOffset.UTC));
        });
    }

    /** Postgres rejects NUL in TEXT; any client can send one inside valid JSON. */
    static String clean(String s) {
        return s == null || s.indexOf('\u0000') < 0 ? s : s.replace("\u0000", "");
    }

    /**
     * Postgres JSONB also rejects the escape sequence for NUL. Removes it only where the backslash
     * starts an escape (preceded by an even number of backslashes), so text like {@code \\u0000}
     * stays valid JSON.
     */
    static final java.util.regex.Pattern JSON_NUL = java.util.regex.Pattern.compile("(?<!\\\\)((?:\\\\\\\\)*)\\\\u0000");

    private String json(Object value) {
        String s = mapper.writeValueAsString(value);
        return s.contains("\\u0000") ? JSON_NUL.matcher(s).replaceAll("$1") : s;
    }

    /** Exception class and SQLState only: driver messages can inline the row values. */
    private static String describe(Throwable e) {
        String state = null;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                state = sql.getSQLState();
                break;
            }
        }
        return e.getClass().getSimpleName() + (state == null ? "" : ", SQLState " + state);
    }
}
