package ai.prahari.embedding;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ai.prahari.common.PrahariProperties;

@Configuration(proxyBeanMethods = false)
public class EmbeddingConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingConfig.class);

    @Bean
    EmbeddingProvider embeddingProvider(PrahariProperties props) {
        String choice = props.embedding().provider();
        if ("local".equalsIgnoreCase(choice)) {
            try {
                EmbeddingProvider local = new LocalOnnxEmbeddingProvider(props.embedding().resourceCacheDir(), props.embedding().modelDir());
                long t0 = System.nanoTime();
                local.embed("warm up the ONNX session so the first request is not slow");
                log.info("Semantic cache embeddings: local ONNX all-MiniLM-L6-v2 (warm-up {} ms)",
                        (System.nanoTime() - t0) / 1_000_000);
                return local;
            } catch (Exception e) {
                log.warn("Local ONNX embedding model failed to load ({}); falling back to hashing embeddings", e.toString());
            }
        }
        log.info("Semantic cache embeddings: hashing (lexical)");
        return new HashingEmbeddingProvider();
    }
}
