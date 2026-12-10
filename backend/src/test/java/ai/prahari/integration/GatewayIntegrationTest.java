package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import ai.prahari.tenancy.Policy;

class GatewayIntegrationTest extends IntegrationTestBase {

    @Test
    void secondIdenticalRequestIsAnExactCacheHit() throws Exception {
        String key = key().plaintext();
        String body = userMessage("How do I reset my password for account " + UUID.randomUUID() + "?", false);

        var first = chat(key, body);
        var second = chat(key, body);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.headers().firstValue("x-prahari-cache")).hasValue("miss");
        assertThat(first.headers().firstValue("x-prahari-provider")).hasValue("simulated-primary");
        assertThat(second.headers().firstValue("x-prahari-cache")).hasValue("exact");
        assertThat(second.headers().firstValue("x-prahari-provider")).hasValue("cache");
        assertThat(json(second).at("/choices/0/message/content").stringValue())
                .isEqualTo(json(first).at("/choices/0/message/content").stringValue());
    }

    @Test
    void noStoreHeaderBypassesCache() throws Exception {
        String key = key().plaintext();
        String body = userMessage("Refund status " + UUID.randomUUID(), false);
        chat(key, body);
        var r = chat(key, body, "x-prahari-cache-control", "no-store");
        assertThat(r.headers().firstValue("x-prahari-cache")).hasValue("bypass");
    }

    @Test
    void piiIsRestoredForCallerButNeverStored() throws Exception {
        String key = key().plaintext();
        String marker = UUID.randomUUID().toString();
        var r = chat(key, userMessage("Update KYC " + marker + ": Aadhaar " + AADHAAR + ", PAN ABCPE1234F", false));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("x-prahari-redactions")).hasValue("2");
        String content = json(r).at("/choices/0/message/content").stringValue();
        assertThat(content).contains(AADHAAR).contains("ABCPE1234F").doesNotContain("[AADHAAR_1]");

        logWriter.drainAll();
        String requestId = r.headers().firstValue("x-prahari-request-id").orElseThrow();
        String loggedPrompt = jdbc.sql("SELECT prompt_redacted FROM request_logs WHERE request_id = ?")
                .param(requestId).query(String.class).single();
        assertThat(loggedPrompt).contains("[AADHAAR_1]").doesNotContain("2345");
        long rawInLogs = jdbc.sql("SELECT count(*) FROM request_logs WHERE prompt_redacted LIKE ? OR response_redacted LIKE ?")
                .params("%" + AADHAAR + "%", "%" + AADHAAR + "%").query(Long.class).single();
        long rawInCache = jdbc.sql("SELECT count(*) FROM cache_entries WHERE prompt_redacted LIKE ? OR response_redacted::text LIKE ?")
                .params("%" + AADHAAR + "%", "%" + AADHAAR + "%").query(Long.class).single();
        assertThat(rawInLogs).isZero();
        assertThat(rawInCache).isZero();
        long cached = jdbc.sql("SELECT count(*) FROM cache_entries WHERE prompt_redacted LIKE ?")
                .param("%" + marker + "%").query(Long.class).single();
        assertThat(cached).isEqualTo(1);
    }

    @Test
    void streamingRestoresPiiAndEndsWithDone() throws Exception {
        String key = key().plaintext();
        var r = chat(key, userMessage("KYC check " + UUID.randomUUID() + " Aadhaar " + AADHAAR, true));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("content-type")).hasValueSatisfying(v -> assertThat(v).startsWith("text/event-stream"));
        List<String> data = new ArrayList<>();
        for (String line : r.body().split("\n")) {
            if (line.startsWith("data: ")) {
                data.add(line.substring(6));
            }
        }
        assertThat(data.getLast()).isEqualTo("[DONE]");
        StringBuilder text = new StringBuilder();
        for (String d : data.subList(0, data.size() - 1)) {
            JsonNode chunk = mapper.readTree(d);
            assertThat(chunk.has("usage")).as("usage only when requested").isFalse();
            JsonNode content = chunk.at("/choices/0/delta/content");
            if (content.isString()) {
                text.append(content.stringValue());
            }
        }
        assertThat(text.toString()).contains(AADHAAR).doesNotContain("[AADHAAR_");
    }

    @Test
    void streamedResponseIsCachedAndServedAsStream() throws Exception {
        String key = key().plaintext();
        String body = userMessage("Opening hours " + UUID.randomUUID(), true);
        chat(key, body);
        var second = chat(key, body);
        assertThat(second.headers().firstValue("x-prahari-cache")).hasValue("exact");
        assertThat(second.body()).contains("data: [DONE]");
    }

    @Test
    void badKeyIs401EvenWithInvalidBody() throws Exception {
        var r = chat("pk_live_nope", "not json");
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(json(r).at("/error/code").stringValue()).isEqualTo("invalid_api_key");
        assertThat(chat(null, "{}").statusCode()).isEqualTo(401);
    }

    @Test
    void revokedKeyIsRejected() throws Exception {
        var issued = key();
        assertThat(chat(issued.plaintext(), userMessage("hi " + UUID.randomUUID(), false)).statusCode()).isEqualTo(200);
        apiKeys.revoke(tenantId(), issued.id());
        assertThat(chat(issued.plaintext(), userMessage("hi", false)).statusCode()).isEqualTo(401);
    }

    @Test
    void invalidRequestsAre4xxInOpenAiShape() throws Exception {
        String key = key().plaintext();
        var unknown = chat(key, "{\"model\":\"nope\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(json(unknown).at("/error/code").stringValue()).isEqualTo("model_not_found");

        var noMessages = chat(key, "{\"model\":\"prahari/fast\",\"messages\":[]}");
        assertThat(noMessages.statusCode()).isEqualTo(400);
        assertThat(json(noMessages).at("/error/type").stringValue()).isEqualTo("invalid_request_error");

        assertThat(chat(key, "[1,2]").statusCode()).isEqualTo(400);
    }

    @Test
    void rateLimitReturns429WithRetryAfter() throws Exception {
        String key = key(policy(Policy.PiiMode.REDACT, 1), null).plaintext();
        assertThat(chat(key, userMessage("first " + UUID.randomUUID(), false)).statusCode()).isEqualTo(200);
        var limited = chat(key, userMessage("second " + UUID.randomUUID(), false));
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(json(limited).at("/error/code").stringValue()).isEqualTo("rate_limit_exceeded");
        assertThat(limited.headers().firstValue("retry-after")).isPresent();
    }

    @Test
    void exhaustedBudgetReturnsInsufficientQuota() throws Exception {
        String key = key(policy(Policy.PiiMode.REDACT, 1000), BigDecimal.ZERO).plaintext();
        var r = chat(key, userMessage("anything " + UUID.randomUUID(), false));
        assertThat(r.statusCode()).isEqualTo(429);
        assertThat(json(r).at("/error/code").stringValue()).isEqualTo("insufficient_quota");
    }

    @Test
    void budgetIsChargedWithActualCost() throws Exception {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("100"));
        var r = chat(issued.plaintext(), userMessage("charge me " + UUID.randomUUID(), false));
        BigDecimal headerCost = new BigDecimal(r.headers().firstValue("x-prahari-cost-inr").orElseThrow());
        var usage = budgets.usage(tenantId(), issued.id());
        assertThat(usage).singleElement().satisfies(u -> {
            assertThat(u.spentInr()).isEqualByComparingTo(headerCost);
            assertThat(u.reservedInr()).isEqualByComparingTo(BigDecimal.ZERO);
        });
    }

    @Test
    void blockPolicyRejectsPii() throws Exception {
        String key = key(policy(Policy.PiiMode.BLOCK, 1000), null).plaintext();
        var r = chat(key, userMessage("My PAN is ABCPE1234F", false));
        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(json(r).at("/error/code").stringValue()).isEqualTo("pii_blocked");
        assertThat(r.body()).doesNotContain("ABCPE1234F");
        assertThat(chat(key, userMessage("no personal data " + UUID.randomUUID(), false)).statusCode()).isEqualTo(200);
    }

    @Test
    void clientCanOnlyTightenPiiMode() throws Exception {
        String key = key().plaintext();
        var r = chat(key, userMessage("PAN ABCPE1234F", false), "x-prahari-pii-mode", "block");
        assertThat(r.statusCode()).isEqualTo(403);
        var allowAttempt = chat(key, userMessage("PAN ABCPE1234F " + UUID.randomUUID(), false), "x-prahari-pii-mode", "allow");
        assertThat(allowAttempt.headers().firstValue("x-prahari-redactions")).hasValue("1");
    }

    @Test
    void modelsListsAliases() throws Exception {
        String key = key().plaintext();
        var r = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(url("/v1/models")))
                .header("Authorization", "Bearer " + key).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(json(r).at("/data/0/id").stringValue()).startsWith("prahari/");
    }
}
