package ai.prahari.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;

import io.micrometer.core.instrument.MeterRegistry;

import ai.prahari.common.PrahariProperties;
import ai.prahari.provider.Usage;

/**
 * Converts token usage to cost. Prices are list prices in USD per million tokens, shown in INR
 * at a configured rate and labelled "estimated at list price" in the UI.
 *
 * <p>A real model without a price row is charged a conservative default rate
 * ({@code prahari.pricing.default-*-per-mtok}) instead of zero. Charging zero would let a key with
 * a budget spend without limit; the default keeps budgets enforced and errs on the side of
 * caution. Every such call is counted in {@code prahari_unpriced_model_lookups_total} and logged
 * once per model, so the missing price row gets noticed and added.
 */
@Service
public class PricingService {

    public record Price(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
    }

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private static final Logger log = LoggerFactory.getLogger(PricingService.class);

    private final JdbcClient jdbc;
    private final BigDecimal inrPerUsd;
    private final LoadingCache<String, Map<String, Price>> prices;
    private final Price defaultPrice;
    private final MeterRegistry meters;
    private final Set<String> warnedModels = ConcurrentHashMap.newKeySet();

    public PricingService(JdbcClient jdbc, PrahariProperties props, MeterRegistry meters,
                          @Value("${prahari.pricing.default-input-per-mtok:1.00}") BigDecimal defaultInputPerMtok,
                          @Value("${prahari.pricing.default-output-per-mtok:5.00}") BigDecimal defaultOutputPerMtok) {
        this.jdbc = jdbc;
        this.inrPerUsd = BigDecimal.valueOf(props.inrPerUsd());
        this.prices = Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).build(k -> load());
        this.defaultPrice = new Price(defaultInputPerMtok, defaultOutputPerMtok);
        this.meters = meters;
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

    /**
     * Cost in INR. A simulated model without a price costs zero; a real model without a price is
     * charged the conservative default rate (see the class comment).
     */
    public BigDecimal costInr(String provider, String model, Usage usage) {
        if (usage == null) {
            return BigDecimal.ZERO;
        }
        Price p = priceOf(provider, model);
        if (p == null) {
            if (provider.startsWith("simulated")) {
                return BigDecimal.ZERO;
            }
            p = defaultPrice;
            meters.counter("prahari_unpriced_model_lookups_total", "provider", provider, "model", model).increment();
            if (warnedModels.add(key(provider, model))) {
                log.warn("No price for {}/{}; charging the default rate. Add a model_pricing row.", provider, model);
            }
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
