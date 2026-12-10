package ai.prahari.embedding;

import org.springframework.ai.transformers.TransformersEmbeddingModel;

/**
 * all-MiniLM-L6-v2 (384 dimensions) running in-process on ONNX Runtime via Spring AI.
 * No API quota and no network call per request; the model files are fetched once and cached
 * on disk (the Docker image pre-fetches them at build time).
 */
public class LocalOnnxEmbeddingProvider implements EmbeddingProvider, AutoCloseable {

    private final TransformersEmbeddingModel model;

    public LocalOnnxEmbeddingProvider(String resourceCacheDir, String modelDir) throws Exception {
        this.model = new TransformersEmbeddingModel();
        this.model.setResourceCacheDirectory(resourceCacheDir);
        java.nio.file.Path dir = java.nio.file.Path.of(modelDir).toAbsolutePath();
        if (java.nio.file.Files.isRegularFile(dir.resolve("model.onnx"))) {
            // Pre-fetched files: no network access at startup.
            this.model.setModelResource("file:" + dir.resolve("model.onnx"));
            this.model.setTokenizerResource("file:" + dir.resolve("tokenizer.json"));
        }
        this.model.afterPropertiesSet();
    }

    @Override
    public String name() {
        return "local-minilm";
    }

    @Override
    public float[] embed(String text) {
        float[] v = model.embed(text);
        HashingEmbeddingProvider.normalize(v);
        return v;
    }

    @Override
    public void close() throws Exception {
        model.close();
    }
}
