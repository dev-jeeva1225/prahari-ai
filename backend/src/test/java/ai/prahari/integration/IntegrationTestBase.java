package ai.prahari.integration;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import ai.prahari.TestcontainersConfiguration;
import ai.prahari.budget.BudgetService;
import ai.prahari.observability.RequestLogWriter;
import ai.prahari.pii.NameFinder;
import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.Policy;
import ai.prahari.tenancy.PolicyRepository;
import ai.prahari.tenancy.TenantBootstrap;

/**
 * Shared setup: one Spring context and one pgvector container for all integration tests
 * (identical configuration means Spring's test context cache reuses them).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "prahari.embedding.provider=hashing",
        "prahari.bootstrap.admin-email=admin@test.local",
        "prahari.bootstrap.admin-password=test-admin-password-1",
        // Ask Prahari answers through the recording provider, so tests see what it sends.
        "prahari.ask.model=" + IntegrationTestBase.CAPTURE_ALIAS})
@Import({TestcontainersConfiguration.class, IntegrationTestBase.NamesConfig.class})
abstract class IntegrationTestBase {

    /**
     * The server's {@link NameFinder} in tests: name detection off, as in the default deployment,
     * unless a test switches in a fake model with {@link SwitchableNameFinder#use}.
     */
    static final class SwitchableNameFinder implements NameFinder {
        private volatile NameFinder delegate = NameFinder.OFF;

        void use(NameFinder finder) {
            delegate = finder;
        }

        void reset() {
            delegate = NameFinder.OFF;
        }

        @Override
        public Status status() {
            return delegate.status();
        }

        @Override
        public List<Span> find(String text) {
            return delegate.find(text);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class NamesConfig {
        @Bean
        @Primary
        SwitchableNameFinder testNameFinder() {
            return new SwitchableNameFinder();
        }
    }

    static final String ADMIN_EMAIL = "admin@test.local";
    static final String ADMIN_PASSWORD = "test-admin-password-1";
    /** Passes the Verhoeff check, so it is detected as an Aadhaar number. */
    static final String AADHAAR = "2345 6789 0124";

    /** Model alias routed to {@link #UPSTREAM}, a fake OpenAI-compatible provider that records requests. */
    static final String CAPTURE_ALIAS = "prahari/capture";

    /**
     * A real HTTP provider for tests that must see the exact bytes the gateway sends upstream.
     * Started once and registered as provider {@code capture}; it is the only provider of
     * {@link #CAPTURE_ALIAS}, so other tests never reach it.
     */
    static final WireMockServer UPSTREAM = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        UPSTREAM.start();
    }

    @DynamicPropertySource
    static void captureProvider(DynamicPropertyRegistry registry) {
        registry.add("prahari.providers.capture.enabled", () -> "true");
        registry.add("prahari.providers.capture.base-url", () -> UPSTREAM.baseUrl() + "/v1");
        registry.add("prahari.providers.capture.api-key", () -> "test-upstream-key");
        registry.add("prahari.routes[" + CAPTURE_ALIAS + "][0].provider", () -> "capture");
        registry.add("prahari.routes[" + CAPTURE_ALIAS + "][0].model", () -> "capture-model");
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ApiKeyService apiKeys;
    @Autowired
    PolicyRepository policies;
    @Autowired
    BudgetService budgets;
    @Autowired
    TenantBootstrap bootstrap;
    @Autowired
    SwitchableNameFinder names;
    @Autowired
    RequestLogWriter logWriter;

    final HttpClient http = HttpClient.newHttpClient();

    /**
     * A unique suffix for prompt text, made of letters only. A random UUID can contain a run of
     * digits that the PII detector reads as a phone or Aadhaar number, which adds a redaction and
     * makes assertions on redaction counts flaky.
     */
    static String uniqueText() {
        StringBuilder sb = new StringBuilder();
        for (char c : UUID.randomUUID().toString().replace("-", "").toCharArray()) {
            sb.append(Character.isDigit(c) ? (char) ('g' + (c - '0')) : c);
        }
        return sb.toString();
    }

    UUID tenantId() {
        return bootstrap.demo().tenantId();
    }

    Policy policy(Policy.PiiMode mode, int rpm) {
        return policies.insert(new Policy(null, tenantId(), "test-" + UUID.randomUUID(), mode,
                PiiType.RULE_BASED, true, true, 0.9, 3600, Set.of(), rpm, 1_000_000, true, List.of()));
    }

    ApiKeyService.IssuedKey key(Policy policy, BigDecimal dailyLimit) {
        var issued = apiKeys.issue(tenantId(), policy.id(), "test-key");
        if (dailyLimit != null) {
            budgets.setLimits(tenantId(), issued.id(), dailyLimit, null);
        }
        return issued;
    }

    ApiKeyService.IssuedKey key() {
        return key(policy(Policy.PiiMode.REDACT, 1000), null);
    }

    String url(String path) {
        return "http://localhost:" + port + path;
    }

    HttpResponse<String> chat(String apiKey, String body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url("/v1/chat/completions")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (apiKey != null) {
            b.header("Authorization", "Bearer " + apiKey);
        }
        for (int i = 0; i < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    String userMessage(String content, boolean stream) {
        var node = mapper.createObjectNode();
        node.put("model", "prahari/fast");
        node.put("stream", stream);
        node.putArray("messages").addObject().put("role", "user").put("content", content);
        return mapper.writeValueAsString(node);
    }

    JsonNode json(HttpResponse<String> r) {
        return mapper.readTree(r.body());
    }
}
