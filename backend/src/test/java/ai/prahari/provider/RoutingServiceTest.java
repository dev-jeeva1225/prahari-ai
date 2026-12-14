package ai.prahari.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.GatewayException;
import ai.prahari.common.PrahariProperties;

class RoutingServiceTest {

    private static final ObjectMapper mapper = JsonMapper.builder().build();

    /** A provider whose behaviour is a supplier: return a response or throw. */
    static final class FakeProvider implements LlmProvider {
        final String name;
        Supplier<ProviderResponse> behaviour;
        /** When set, stream() returns this instead of a one-chunk stream built from {@code behaviour}. */
        Supplier<ProviderStream> streamBehaviour;
        final AtomicInteger calls = new AtomicInteger();
        String lastModel;

        FakeProvider(String name, Supplier<ProviderResponse> behaviour) {
            this.name = name;
            this.behaviour = behaviour;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public ProviderResponse chat(ObjectNode body, CallOptions options) {
            calls.incrementAndGet();
            lastModel = body.get("model").stringValue();
            return behaviour.get();
        }

        @Override
        public ProviderStream stream(ObjectNode body, CallOptions options) {
            calls.incrementAndGet();
            if (streamBehaviour != null) {
                return streamBehaviour.get();
            }
            ProviderResponse r = behaviour.get();
            return new ProviderStream() {
                boolean sent;

                @Override
                public ObjectNode next() {
                    if (sent) {
                        return null;
                    }
                    sent = true;
                    return r.body();
                }

                @Override
                public Usage usage() {
                    return null;
                }

                @Override
                public void close() {
                }
            };
        }
    }

    private ProviderRegistry registry;
    private RoutingService routing;
    private FakeProvider primary;
    private FakeProvider fallback;

    private static ProviderResponse ok(String name) {
        ObjectNode body = mapper.createObjectNode().put("from", name);
        return new ProviderResponse(body, new Usage(1, 1, false));
    }

    @BeforeEach
    void setUp() {
        PrahariProperties props = new PrahariProperties(1_000_000, 100, 88.0,
                new PrahariProperties.Security("p", "x".repeat(32), Duration.ofHours(1), false),
                new PrahariProperties.Cache(0.3),
                new PrahariProperties.Embedding("hashing", "/tmp"),
                null,
                Map.of("simulated", new PrahariProperties.ProviderSettings(false, null, null)),
                Map.of(), new PrahariProperties.Demo(true, 10, 7), null, new PrahariProperties.Bootstrap(null, null, false));
        registry = new ProviderRegistry(props, mapper);
        primary = new FakeProvider("primary", () -> ok("primary"));
        fallback = new FakeProvider("fallback", () -> ok("fallback"));
        registry.register(primary);
        registry.register(fallback);
        registry.defineRoute("alias", List.of(new PrahariProperties.RouteTarget("primary", "p-model"),
                new PrahariProperties.RouteTarget("fallback", "f-model")));
        routing = new RoutingService(registry, new SimpleMeterRegistry());
    }

    private RoutingService.ChatResult call(List<Attempt> attempts) {
        return routing.chat("alias", mapper.createObjectNode().put("model", "alias"), CallOptions.defaults(),
                routing.sharedBreakers(), attempts);
    }

    @Test
    void usesPrimaryAndRewritesModel() {
        List<Attempt> attempts = new ArrayList<>();
        var r = call(attempts);
        assertThat(r.provider()).isEqualTo("primary");
        assertThat(primary.lastModel).isEqualTo("p-model");
        assertThat(attempts).extracting(Attempt::outcome).containsExactly("success");
        assertThat(fallback.calls).hasValue(0);
    }

    @Test
    void fallsBackOnRetryableFailure() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 503, "down", null);
        };
        List<Attempt> attempts = new ArrayList<>();
        var r = call(attempts);
        assertThat(r.provider()).isEqualTo("fallback");
        assertThat(fallback.lastModel).isEqualTo("f-model");
        assertThat(attempts).extracting(Attempt::outcome).containsExactly("failed", "success");
    }

    @Test
    void doesNotFallBackOnClientError() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 400, "bad request", null);
        };
        List<Attempt> attempts = new ArrayList<>();
        assertThatThrownBy(() -> call(attempts))
                .isInstanceOfSatisfying(GatewayException.class, e -> assertThat(e.status()).isEqualTo(400));
        assertThat(fallback.calls).hasValue(0);
        assertThat(attempts).extracting(Attempt::outcome).containsExactly("rejected");
    }

    @Test
    void allProvidersFailingGives503() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 503, "down", null);
        };
        fallback.behaviour = () -> {
            throw ProviderException.fromStatus("fallback", 429, "busy", Duration.ofSeconds(3));
        };
        assertThatThrownBy(() -> call(new ArrayList<>()))
                .isInstanceOfSatisfying(GatewayException.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo("all_providers_failed");
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(3));
                });
    }

    @Test
    void circuitOpensAfterRepeatedFailuresAndSkipsProvider() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 503, "down", null);
        };
        for (int i = 0; i < 5; i++) {
            call(new ArrayList<>());
        }
        assertThat(primary.calls).hasValue(5);

        List<Attempt> attempts = new ArrayList<>();
        var r = call(attempts);
        assertThat(r.provider()).isEqualTo("fallback");
        assertThat(primary.calls).hasValue(5); // no sixth network call
        assertThat(attempts.getFirst().outcome()).isEqualTo("skipped");
        assertThat(attempts.getFirst().reason()).isEqualTo("circuit_open");
    }

    @Test
    void clientErrorsDoNotTripTheBreaker() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 400, "bad", null);
        };
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> call(new ArrayList<>())).isInstanceOf(GatewayException.class);
        }
        assertThat(primary.calls).hasValue(6);
    }

    @Test
    void unknownAliasIs404() {
        assertThatThrownBy(() -> routing.chat("nope", mapper.createObjectNode(), CallOptions.defaults(),
                routing.sharedBreakers(), new ArrayList<>()))
                .isInstanceOfSatisfying(GatewayException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void streamFallsBackWhenFirstChunkFails() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 502, "down", null);
        };
        List<Attempt> attempts = new ArrayList<>();
        var r = routing.stream("alias", mapper.createObjectNode().put("model", "alias"), CallOptions.defaults(),
                routing.sharedBreakers(), attempts);
        assertThat(r.provider()).isEqualTo("fallback");
        assertThat(r.firstChunk().get("from").stringValue()).isEqualTo("fallback");
    }

    @Test
    void simulatedProviderHonoursRequestScopedFault() {
        var sim = new SimulatedProvider("sim", Duration.ZERO, Duration.ZERO, mapper);
        ObjectNode body = (ObjectNode) mapper.readTree("{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi [PAN_1]\"}]}");
        assertThat(sim.chat(body, CallOptions.defaults()).body().toString()).contains("[PAN_1]");
        var faulted = new CallOptions(Duration.ofSeconds(1), new FaultPlan(java.util.Set.of("sim"), 503));
        assertThatThrownBy(() -> sim.chat(body, faulted)).isInstanceOf(ProviderException.class);
    }

    /** A stream whose pulls fail with the given exception. */
    private static ProviderStream failingStream(RuntimeException failure) {
        return new ProviderStream() {
            @Override
            public ObjectNode next() {
                throw failure;
            }

            @Override
            public Usage usage() {
                return null;
            }

            @Override
            public void close() {
            }
        };
    }

    private RoutingService.StreamResult stream(List<Attempt> attempts) {
        return routing.stream("alias", mapper.createObjectNode().put("model", "alias"), CallOptions.defaults(),
                routing.sharedBreakers(), attempts);
    }

    @Test
    void streamFallsBackWhenTheFirstPullFails() {
        // Headers were fine, then the first read broke, even with an error the provider called non-retryable.
        primary.streamBehaviour = () -> failingStream(
                new ProviderException("primary", 502, false, "stream_error", "primary stream error: boom", null, null));
        List<Attempt> attempts = new ArrayList<>();

        var r = stream(attempts);

        assertThat(r.provider()).isEqualTo("fallback");
        assertThat(attempts).extracting(Attempt::outcome).containsExactly("failed", "success");
        assertThat(routing.sharedBreakers().circuitBreaker("primary").getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    void midStreamFailureIsRecordedOnTheAttemptAndTheBreaker() {
        List<Attempt> attempts = new ArrayList<>();
        var r = stream(attempts);
        var breaker = routing.sharedBreakers().circuitBreaker("primary");
        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isZero(); // decided when the stream ends

        r.outcome().failed(ProviderException.connection("primary", new java.io.IOException("reset")));
        r.outcome().succeeded(); // ignored: the first report wins

        assertThat(attempts).singleElement().satisfies(a -> {
            assertThat(a.outcome()).isEqualTo("failed");
            assertThat(a.reason()).isEqualTo("connection_failed");
        });
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isZero();
    }

    @Test
    void completedStreamCountsAsSuccess() {
        var r = stream(new ArrayList<>());
        r.outcome().succeeded();
        assertThat(routing.sharedBreakers().circuitBreaker("primary").getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
    }

    @Test
    void upstreamAuthFailureFallsBackAndEndsIn502WhenNothingElseWorks() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 401, "primary returned 401: API key not valid", null);
        };
        var r = call(new ArrayList<>());
        assertThat(r.provider()).isEqualTo("fallback");

        fallback.behaviour = () -> {
            throw ProviderException.fromStatus("fallback", 404, "fallback returned 404: model gone", null);
        };
        assertThatThrownBy(() -> call(new ArrayList<>()))
                .isInstanceOfSatisfying(GatewayException.class, e -> {
                    assertThat(e.status()).isEqualTo(502);
                    assertThat(e.code()).isEqualTo("all_providers_failed");
                });
    }

    @Test
    void errorsReturnedToCallersDoNotLeakProviderDetails() {
        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 400, "primary returned 400: <html>internal trace</html>", null);
        };
        assertThatThrownBy(() -> call(new ArrayList<>()))
                .isInstanceOfSatisfying(GatewayException.class, e -> assertThat(e.getMessage())
                        .doesNotContain("primary").doesNotContain("internal trace"));

        primary.behaviour = () -> {
            throw ProviderException.fromStatus("primary", 503, "primary returned 503: upstream debug text", null);
        };
        fallback.behaviour = primary.behaviour;
        assertThatThrownBy(() -> call(new ArrayList<>()))
                .isInstanceOfSatisfying(GatewayException.class, e -> assertThat(e.getMessage())
                        .doesNotContain("primary").doesNotContain("debug text"));
    }

    @Test
    void unexpectedAdapterErrorReleasesTheBreakerPermission() {
        primary.behaviour = () -> {
            throw new IllegalStateException("adapter bug");
        };
        List<Attempt> attempts = new ArrayList<>();
        assertThatThrownBy(() -> call(attempts)).isInstanceOf(IllegalStateException.class);
        var metrics = routing.sharedBreakers().circuitBreaker("primary").getMetrics();
        assertThat(metrics.getNumberOfFailedCalls()).isEqualTo(1);
        assertThat(attempts).extracting(Attempt::outcome).containsExactly("failed");
    }
}
