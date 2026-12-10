package ai.prahari.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;

import ai.prahari.common.PrahariProperties;
import ai.prahari.provider.Usage;

/**
 * Converts token usage to cost. Prices are list prices in USD per million tokens, shown in INR
 * at a configured rate and labelled "estimated at list price" in the UI.
 */
@Service
public class PricingService {

    public record Price(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
    }

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final JdbcClient jdbc;
    private final BigDecimal inrPerUsd;
    private final LoadingCache<String, Map<String, Price>> prices;

    public PricingService(JdbcClient jdbc, PrahariProperties props) {
        this.jdbc = jdbc;
        this.inrPerUsd = BigDecimal.valueOf(props.inrPerUsd());
        this.prices = Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).build(k -> load());
    }

    private Map<String, Price> load() {
        return jdbc.sql("""
                SELECT DISTINCT ON (provider, model) provider, model, input_per_mtok, output_per_mtok
                FROM model_pricing WHERE effective_from <= CURRENT_DATE
                ORDER BY provider, model, effective_from DESC""")
                .query((rs, i) -> Map.entry(key(rs.getString("provider"), rs.getString("model")),
                        new Price(rs.getBigDecimal("input_per_mtok"), rs.getBigDecimal("output_per_mtok"))))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Cost in INR, or zero when the model has no price configured. */
    public BigDecimal costInr(String provider, String model, Usage usage) {
        Price p = priceOf(provider, model);
        if (p == null || usage == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal usd = p.inputPerMillion().multiply(BigDecimal.valueOf(usage.promptTokens()))
                .add(p.outputPerMillion().multiply(BigDecimal.valueOf(usage.completionTokens())))
                .divide(MILLION, 10, RoundingMode.HALF_UP);
        return usd.multiply(inrPerUsd).setScale(6, RoundingMode.HALF_UP);
    }

    public Price priceOf(String provider, String model) {
        Map<String, Price> all = prices.get("all");
        Price exact = all.get(key(provider, model));
        if (exact != null) {
            return exact;
        }
        // Simulated providers share one price list regardless of instance name.
        return provider.startsWith("simulated") ? all.get(key("simulated", model)) : null;
    }

    private static String key(String provider, String model) {
        return provider + "\u0000" + model;
    }
}
