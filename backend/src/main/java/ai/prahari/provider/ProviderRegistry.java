package ai.prahari.provider;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import ai.prahari.common.PrahariProperties;

/** Builds the configured providers and resolves model aliases to fallback chains. */
@Component
public class ProviderRegistry {

    private static final Logger log = LoggerFactory.getLogger(ProviderRegistry.class);

    public static final String SIMULATED_PRIMARY = "simulated-primary";
    public static final String SIMULATED_FALLBACK = "simulated-fallback";

    private final Map<String, LlmProvider> providers = new LinkedHashMap<>();
    private final Map<String, List<PrahariProperties.RouteTarget>> routes;

    public ProviderRegistry(PrahariProperties props, ObjectMapper mapper) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .version(HttpClient.Version.HTTP_1_1)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();

        PrahariProperties.ProviderSettings sim = props.providers().get("simulated");
        if (sim == null || sim.enabled()) {
            register(new SimulatedProvider(SIMULATED_PRIMARY, Duration.ofMillis(700), Duration.ofMillis(25), mapper));
            register(new SimulatedProvider(SIMULATED_FALLBACK, Duration.ofMillis(450), Duration.ofMillis(20), mapper));
        }
        props.providers().forEach((name, settings) -> {
            if (name.equals("simulated") || !settings.enabled()) {
                return;
            }
            if (settings.apiKey() == null || settings.apiKey().isBlank()) {
                log.warn("Provider '{}' is enabled but has no API key; skipping it", name);
                return;
            }
            register(new OpenAiCompatibleProvider(name, settings.baseUrl(), settings.apiKey(), http, mapper));
        });

        this.routes = new LinkedHashMap<>();
        props.routes().forEach((alias, chain) -> {
            List<PrahariProperties.RouteTarget> available = chain.stream()
                    .filter(t -> providers.containsKey(t.provider()))
                    .toList();
            // A simulated provider is only a stand-in for when no real one is configured. If a real
            // provider is available, never fall back to fake answers on real traffic.
            boolean anyReal = available.stream().anyMatch(t -> !t.provider().startsWith("simulated"));
            boolean allSimulatedInConfig = chain.stream().allMatch(t -> t.provider().startsWith("simulated"));
            List<PrahariProperties.RouteTarget> usable = anyReal && !allSimulatedInConfig
                    ? available.stream().filter(t -> !t.provider().startsWith("simulated")).toList()
                    : available;
            if (usable.isEmpty()) {
                log.warn("Model alias '{}' has no available provider; it will be hidden", alias);
            } else {
                routes.put(alias, usable);
            }
        });
        log.info("Providers: {}; model aliases: {}", providers.keySet(), routes.keySet());
    }

    /** Visible for tests: register or replace a provider. */
    public void register(LlmProvider provider) {
        providers.put(provider.name(), provider);
    }

    /** Visible for tests and dynamic config: define or replace an alias. */
    public void defineRoute(String alias, List<PrahariProperties.RouteTarget> chain) {
        routes.put(alias, List.copyOf(chain));
    }

    public Optional<LlmProvider> provider(String name) {
        return Optional.ofNullable(providers.get(name));
    }

    public Optional<List<PrahariProperties.RouteTarget>> route(String alias) {
        return Optional.ofNullable(routes.get(alias));
    }

    /** True when the alias's chain has a provider other than the simulated ones: calls cost real quota. */
    public boolean hasRealProvider(String alias) {
        return route(alias).map(chain -> chain.stream().anyMatch(t -> !t.provider().startsWith("simulated")))
                .orElse(false);
    }

    public List<String> aliases() {
        return List.copyOf(routes.keySet());
    }
}
