package ai.prahari.observability;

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
 * and counted rather than slowing the gateway down; on shutdown the queue is drained.
 * Trade-off: logs still in the queue are lost if the process crashes (documented in ADR).
 */
@Component
public class RequestLogWriter implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RequestLogWriter.class);
    private static final int BATCH = 200;

    private final BlockingQueue<RequestLogEntry> queue = new ArrayBlockingQueue<>(10_000);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Counter dropped;
    /** Entries accepted but not yet written: queued plus any batch the worker is inserting. */
    private final AtomicInteger unwritten = new AtomicInteger();
    private volatile boolean running;
    private Thread worker;

    public RequestLogWriter(JdbcTemplate jdbc, ObjectMapper mapper, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.dropped = meters.counter("prahari_request_logs_dropped_total");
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
            worker.interrupt();
            try {
                worker.join(5_000);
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

    private void loop() {
        List<RequestLogEntry> batch = new ArrayList<>(BATCH);
        while (running) {
            try {
                RequestLogEntry first = queue.poll(500, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, BATCH - 1);
                write(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.error("Failed to write {} request log entries", batch.size(), e);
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
                write(batch);
            } catch (RuntimeException e) {
                log.error("Failed to write {} request log entries during drain", batch.size(), e);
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

    private void write(List<RequestLogEntry> batch) {
        jdbc.batchUpdate("""
                INSERT INTO request_logs (id, tenant_id, api_key_id, request_id, model_alias, provider, model, status,
                    http_status, error_code, cache_outcome, similarity, prompt_tokens, completion_tokens, cost_inr,
                    saved_inr, redaction_counts, fallback_chain, stage_timings, latency_ms, streamed,
                    prompt_redacted, response_redacted, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, e) -> {
                    ps.setObject(1, e.id());
                    ps.setObject(2, e.tenantId());
                    ps.setObject(3, e.apiKeyId());
                    ps.setString(4, e.requestId());
                    ps.setString(5, e.modelAlias());
                    ps.setString(6, e.provider());
                    ps.setString(7, e.model());
                    ps.setString(8, e.status());
                    ps.setInt(9, e.httpStatus());
                    ps.setString(10, e.errorCode());
                    ps.setString(11, e.cacheOutcome());
                    ps.setObject(12, e.similarity());
                    ps.setInt(13, e.promptTokens());
                    ps.setInt(14, e.completionTokens());
                    ps.setBigDecimal(15, e.costInr());
                    ps.setBigDecimal(16, e.savedInr());
                    ps.setString(17, mapper.writeValueAsString(e.redactionCounts()));
                    ps.setString(18, mapper.writeValueAsString(e.fallbackChain()));
                    ps.setString(19, mapper.writeValueAsString(e.stageTimings()));
                    ps.setInt(20, (int) e.latencyMs());
                    ps.setBoolean(21, e.streamed());
                    ps.setString(22, e.promptRedacted());
                    ps.setString(23, e.responseRedacted());
                    ps.setObject(24, OffsetDateTime.ofInstant(e.createdAt(), ZoneOffset.UTC));
                });
    }
}
