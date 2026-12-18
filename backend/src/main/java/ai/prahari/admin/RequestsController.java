package ai.prahari.admin;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import ai.prahari.admin.auth.AdminPrincipal;
import ai.prahari.observability.LiveEvents;

/** Request explorer, metrics, and the live event stream for the dashboard. */
@RestController
@RequestMapping("/api/v1")
public class RequestsController {

    public record RequestSummary(UUID id, String requestId, String modelAlias, String provider, String status,
                                 int httpStatus, String errorCode, String cacheOutcome, Double similarity,
                                 int promptTokens, int completionTokens, BigDecimal costInr, BigDecimal savedInr,
                                 JsonNode redactionCounts, int attempts, long latencyMs, boolean streamed,
                                 Instant createdAt) {
    }

    public record RequestDetail(RequestSummary summary, String model, JsonNode fallbackChain, JsonNode stageTimings,
                                String promptRedacted, String responseRedacted, UUID apiKeyId,
                                String outputGuardAction, int outputGuardHits) {
    }

    public record Page<T>(List<T> items, String nextCursor) {
    }

    public record Summary(long requests, long errors, long cacheHits, long guardBlocked, double cacheHitRate,
                          BigDecimal costInr, BigDecimal savedInr, Double p50LatencyMs, Double p95LatencyMs,
                          Double p95CacheHitMs, Double p95ProviderMs, long redactions, long fallbacks) {
    }

    public record Point(Instant bucket, long requests, long errors, long cacheHits, BigDecimal costInr,
                        BigDecimal savedInr, Double p95LatencyMs) {
    }

    private static final String SUMMARY_COLUMNS = """
            id, request_id, model_alias, provider, status, http_status, error_code, cache_outcome, similarity,
            prompt_tokens, completion_tokens, cost_inr, saved_inr, redaction_counts::text AS redactions,
            jsonb_array_length(fallback_chain) AS attempts, latency_ms, streamed, created_at""";

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final LiveEvents liveEvents;

    public RequestsController(JdbcClient jdbc, ObjectMapper mapper, LiveEvents liveEvents) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.liveEvents = liveEvents;
    }

    @GetMapping("/requests")
    public Page<RequestSummary> list(@AuthenticationPrincipal AdminPrincipal me,
                                     @RequestParam(defaultValue = "50") int limit,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(required = false) String model,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String cache) {
        int size = Math.clamp(limit, 1, 200);
        StringBuilder sql = new StringBuilder("SELECT " + SUMMARY_COLUMNS + " FROM request_logs WHERE tenant_id = :tenant");
        Map<String, Object> params = new java.util.HashMap<>();
        params.put("tenant", me.tenantId());
        if (cursor != null && !cursor.isBlank()) {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
            if (parts.length != 2) {
                throw new AdminExceptionHandler.BadRequestException("Invalid cursor.");
            }
            sql.append(" AND (created_at, id) < (:cursorTime, :cursorId)");
            params.put("cursorTime", OffsetDateTime.parse(parts[0]));
            params.put("cursorId", UUID.fromString(parts[1]));
        }
        if (model != null && !model.isBlank()) {
            sql.append(" AND model_alias = :model");
            params.put("model", model);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = :status");
            params.put("status", status);
        }
        if (cache != null && !cache.isBlank()) {
            sql.append(" AND cache_outcome = :cache");
            params.put("cache", cache);
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");
        params.put("limit", size + 1);
        List<RequestSummary> rows = new ArrayList<>(jdbc.sql(sql.toString()).params(params).query(this::summary).list());
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            RequestSummary last = rows.getLast();
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (OffsetDateTime.ofInstant(last.createdAt(), ZoneOffset.UTC) + "|" + last.id())
                            .getBytes(StandardCharsets.UTF_8));
        }
        return new Page<>(rows, next);
    }

    /**
     * Looks a request up by its row id (UUID, used by the dashboard) or by the public
     * {@code req_...} id that callers see in the {@code x-prahari-request-id} header.
     */
    @GetMapping("/requests/{id}")
    public RequestDetail detail(@AuthenticationPrincipal AdminPrincipal me, @PathVariable String id) {
        boolean publicId = id.startsWith("req_");
        Object key = publicId ? id : UUID.fromString(id);
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + ", model, fallback_chain::text AS chain, stage_timings::text AS timings,"
                        + " prompt_redacted, response_redacted, api_key_id, output_guard_action, output_guard_hits FROM request_logs WHERE tenant_id = ? AND "
                        + (publicId ? "request_id" : "id") + " = ?")
                .params(me.tenantId(), key)
                .query((rs, i) -> new RequestDetail(summary(rs, i), rs.getString("model"),
                        mapper.readTree(rs.getString("chain")), mapper.readTree(rs.getString("timings")),
                        rs.getString("prompt_redacted"), rs.getString("response_redacted"),
                        rs.getObject("api_key_id", UUID.class), rs.getString("output_guard_action"),
                        rs.getInt("output_guard_hits")))
                .optional()
                .orElseThrow(() -> new AdminExceptionHandler.NotFoundException("Request not found"));
    }

    @GetMapping("/metrics/summary")
    public Summary summary(@AuthenticationPrincipal AdminPrincipal me, @RequestParam(defaultValue = "24h") String range) {
        OffsetDateTime since = since(range);
        return jdbc.sql("""
                SELECT count(*) AS requests,
                       count(*) FILTER (WHERE status = 'error') AS errors,
                       count(*) FILTER (WHERE cache_outcome IN ('exact', 'semantic')) AS hits,
                       count(*) FILTER (WHERE cache_outcome = 'guard_blocked') AS blocked,
                       coalesce(sum(cost_inr), 0) AS cost, coalesce(sum(saved_inr), 0) AS saved,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms) AS p50,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS p95,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)
                           FILTER (WHERE cache_outcome IN ('exact', 'semantic')) AS p95_hit,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)
                           FILTER (WHERE cache_outcome NOT IN ('exact', 'semantic') AND status = 'success') AS p95_provider,
                       coalesce(sum((SELECT coalesce(sum(value::int), 0) FROM jsonb_each_text(redaction_counts))), 0) AS redactions,
                       count(*) FILTER (WHERE jsonb_array_length(fallback_chain) > 1) AS fallbacks
                FROM request_logs WHERE tenant_id = ? AND created_at >= ?""")
                .params(me.tenantId(), since)
                .query((rs, i) -> {
                    long requests = rs.getLong("requests");
                    long hits = rs.getLong("hits");
                    return new Summary(requests, rs.getLong("errors"), hits, rs.getLong("blocked"),
                            requests == 0 ? 0 : (double) hits / requests, rs.getBigDecimal("cost"),
                            rs.getBigDecimal("saved"), nullableDouble(rs, "p50"), nullableDouble(rs, "p95"),
                            nullableDouble(rs, "p95_hit"), nullableDouble(rs, "p95_provider"),
                            rs.getLong("redactions"), rs.getLong("fallbacks"));
                })
                .single();
    }

    @GetMapping("/metrics/timeseries")
    public List<Point> timeseries(@AuthenticationPrincipal AdminPrincipal me, @RequestParam(defaultValue = "24h") String range) {
        OffsetDateTime since = since(range);
        String bucket = switch (range) {
            case "1h" -> "2 minutes";
            case "7d" -> "6 hours";
            default -> "1 hour";
        };
        return jdbc.sql("""
                SELECT date_bin(CAST(? AS interval), created_at, TIMESTAMPTZ '2026-01-01') AS bucket,
                       count(*) AS requests,
                       count(*) FILTER (WHERE status = 'error') AS errors,
                       count(*) FILTER (WHERE cache_outcome IN ('exact', 'semantic')) AS hits,
                       coalesce(sum(cost_inr), 0) AS cost, coalesce(sum(saved_inr), 0) AS saved,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS p95
                FROM request_logs WHERE tenant_id = ? AND created_at >= ?
                GROUP BY bucket ORDER BY bucket""")
                .params(bucket, me.tenantId(), since)
                .query((rs, i) -> new Point(rs.getObject("bucket", OffsetDateTime.class).toInstant(),
                        rs.getLong("requests"), rs.getLong("errors"), rs.getLong("hits"), rs.getBigDecimal("cost"),
                        rs.getBigDecimal("saved"), nullableDouble(rs, "p95")))
                .list();
    }

    @GetMapping(path = "/events/stream", produces = "text/event-stream")
    public SseEmitter events(@AuthenticationPrincipal AdminPrincipal me, HttpServletResponse response) {
        // Proxies (nginx, the Vercel rewrite) must pass each event through at once, not buffer the stream.
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");
        return liveEvents.subscribe(me.tenantId());
    }

    private RequestSummary summary(ResultSet rs, int row) throws SQLException {
        return new RequestSummary(rs.getObject("id", UUID.class), rs.getString("request_id"),
                rs.getString("model_alias"), rs.getString("provider"), rs.getString("status"),
                rs.getInt("http_status"), rs.getString("error_code"), rs.getString("cache_outcome"),
                nullableDouble(rs, "similarity"), rs.getInt("prompt_tokens"), rs.getInt("completion_tokens"),
                rs.getBigDecimal("cost_inr"), rs.getBigDecimal("saved_inr"), mapper.readTree(rs.getString("redactions")),
                rs.getInt("attempts"), rs.getLong("latency_ms"), rs.getBoolean("streamed"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    private static OffsetDateTime since(String range) {
        Duration d = switch (range) {
            case "1h" -> Duration.ofHours(1);
            case "24h" -> Duration.ofHours(24);
            case "7d" -> Duration.ofDays(7);
            default -> throw new AdminExceptionHandler.BadRequestException("range must be one of 1h, 24h, 7d");
        };
        return OffsetDateTime.now(ZoneOffset.UTC).minus(d);
    }
}
