package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import ai.prahari.observability.RequestLogEntry;
import ai.prahari.observability.RequestLogWriter;
import ai.prahari.provider.Attempt;

class RequestLogWriterIntegrationTest extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void oneBadRowDoesNotDropTheBatchAndNulBytesAreStripped() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RequestLogWriter writer = new RequestLogWriter(jdbcTemplate, mapper, meters);
        String run = UUID.randomUUID().toString();

        RequestLogEntry good = entry(tenantId(), run, "plain prompt");
        RequestLogEntry withNul = entry(tenantId(), run, "before\u0000after");
        // A tenant that does not exist violates the foreign key: the database rejects this row.
        RequestLogEntry bad = entry(UUID.randomUUID(), run, "orphan");

        writer.submit(good);
        writer.submit(bad);
        writer.submit(withNul);
        writer.drainAll();

        List<String> prompts = jdbc.sql("SELECT prompt_redacted FROM request_logs WHERE request_id = ? ORDER BY prompt_redacted")
                .param(run).query(String.class).list();
        assertThat(prompts).containsExactly("beforeafter", "plain prompt");
        assertThat(meters.counter("prahari_request_logs_failed_total").count()).isEqualTo(1.0);
    }

    @Test
    void stopWritesEverythingAcceptedBeforeIt() {
        RequestLogWriter writer = new RequestLogWriter(jdbcTemplate, mapper, new SimpleMeterRegistry());
        String run = UUID.randomUUID().toString();
        writer.start();
        for (int i = 0; i < 500; i++) {
            writer.submit(entry(tenantId(), run, "prompt " + i));
        }

        writer.stop();

        Long rows = jdbc.sql("SELECT count(*) FROM request_logs WHERE request_id = ?").param(run).query(Long.class).single();
        assertThat(rows).isEqualTo(500L);
    }

    @Test
    void stopsAfterTheWebServer() {
        // Graceful shutdown runs at DEFAULT_PHASE - 1024 and the server stops at DEFAULT_PHASE - 2048;
        // lower phases stop later, so requests finishing during graceful shutdown still get logged.
        assertThat(logWriter.getPhase()).isLessThan(SmartLifecycle.DEFAULT_PHASE - 2048);
    }

    private static RequestLogEntry entry(UUID tenant, String requestId, String prompt) {
        return new RequestLogEntry(UUID.randomUUID(), tenant, null, null, requestId, "prahari/fast",
                "simulated-primary", "sim-primary", "success", 200, null, "miss", null, 1, 1, BigDecimal.ZERO,
                BigDecimal.ZERO, Map.of(), List.of(new Attempt("simulated-primary", "sim-primary", "success", 200,
                        "reason\u0000x", 3)), Map.of(), 5, false, prompt, null, null, 0, Instant.now());
    }
}
