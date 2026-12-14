package ai.prahari.common;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ai.prahari.pii.LoadingNameFinder;
import ai.prahari.pii.NameFinder;
import ai.prahari.pii.OnnxNameModel;

/**
 * Provides the {@link NameFinder}. With {@code prahari.pii.names.enabled=false} (the default) it
 * is {@link NameFinder#OFF} and no model is ever loaded. When enabled, the model loads on a
 * background thread once the application is ready, so startup and the health check are not
 * delayed; until it is ready, requests whose policy needs names get a 503 (ADR-0015).
 */
@Configuration(proxyBeanMethods = false)
public class NameDetectionConfig {

    private static final Logger log = LoggerFactory.getLogger(NameDetectionConfig.class);

    /** Spring closes the {@link LoadingNameFinder} (and its model) on shutdown through its {@code close()}. */
    @Bean
    NameFinder nameFinder(PrahariProperties props) {
        return props.pii().names().enabled() ? new LoadingNameFinder() : NameFinder.OFF;
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> nameModelLoader(NameFinder finder, PrahariProperties props) {
        return event -> {
            if (!(finder instanceof LoadingNameFinder loading)) {
                log.info("Name detection: off (set PRAHARI_PII_NAMES_ENABLED=true to turn it on)");
                return;
            }
            Path dir = Path.of(props.pii().names().modelDir());
            Thread.ofPlatform().name("name-model-load").daemon().start(() -> {
                long t0 = System.nanoTime();
                try {
                    loading.load(() -> OnnxNameModel.open(dir));
                    log.info("Name detection: distilbert-NER ready in {} ms", (System.nanoTime() - t0) / 1_000_000);
                } catch (RuntimeException | Error e) {
                    log.error("Name detection: model failed to load from {}; policies with PERSON get 503 until fixed",
                            dir, e);
                }
            });
        };
    }
}
