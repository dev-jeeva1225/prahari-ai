package ai.prahari.embedding;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import ai.prahari.common.NativeCallPool;

/**
 * all-MiniLM-L6-v2 (384 dimensions) running in-process on ONNX Runtime: tokenize, run the
 * model, mean-pool the token vectors over the attention mask. No API quota and no network
 * call per request; the Docker image ships the model files.
 *
 * <p>Memory matters on a 512 MB host. The session is created from the file path, so the
 * ~90 MB model is never copied into the Java heap, and the session uses no CPU memory arena
 * or memory-pattern cache. Mean pooling is plain Java: an earlier version used Spring AI's
 * wrapper, which pooled with DJL NDArrays and so loaded the PyTorch engine (hundreds of MB,
 * downloaded at runtime). Together that exceeded 512 MB during startup.
 *
 * <p>Inference and tokenization are native (JNI) calls, so they run on a {@link NativeCallPool}
 * of platform threads. When its queue is full the call fails fast and the gateway skips the
 * cache instead of piling up work.
 */
public class LocalOnnxEmbeddingProvider implements EmbeddingProvider, AutoCloseable {

    /** The model's input limit in tokens, including the [CLS] and [SEP] special tokens. */
    static final int MAX_TOKENS = 128;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final boolean needsTokenTypeIds;
    /** Tokenizer with the model's own settings from tokenizer.json (truncate and pad to 128). */
    private final HuggingFaceTokenizer tokenizer;
    /** Untruncated tokenizer for counting. */
    private final HuggingFaceTokenizer counter;
    private final NativeCallPool pool;

    public LocalOnnxEmbeddingProvider(String modelDir) throws Exception {
        Path dir = Path.of(modelDir).toAbsolutePath();
        Path modelFile = dir.resolve("model.onnx");
        Path tokenizerFile = dir.resolve("tokenizer.json");
        if (!Files.isRegularFile(modelFile) || !Files.isRegularFile(tokenizerFile)) {
            throw new IllegalStateException("model.onnx and tokenizer.json not found in " + dir
                    + " (run scripts/fetch-embedding-model.sh)");
        }
        try (InputStream in = Files.newInputStream(tokenizerFile)) {
            this.tokenizer = HuggingFaceTokenizer.newInstance(in, Map.of());
        }
        this.counter = HuggingFaceTokenizer.builder()
                .optTokenizerPath(tokenizerFile)
                .optTruncation(false)
                .optPadding(false)
                .build();
        this.environment = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            this.session = environment.createSession(modelFile.toString(), options);
        }
        this.needsTokenTypeIds = session.getInputNames().contains("token_type_ids");
        int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors()));
        this.pool = new NativeCallPool("onnx-embed", threads, 256, TIMEOUT);
    }

    @Override
    public String name() {
        return "local-minilm";
    }

    @Override
    public float[] embed(String text) {
        return pool.call(() -> {
            float[] v = infer(text);
            HashingEmbeddingProvider.normalize(v);
            return v;
        });
    }

    private float[] infer(String text) throws OrtException {
        Encoding encoding = tokenizer.encode(text);
        long[] mask = encoding.getAttentionMask();
        try (OnnxTensor ids = OnnxTensor.createTensor(environment, new long[][] {encoding.getIds()});
                OnnxTensor attention = OnnxTensor.createTensor(environment, new long[][] {mask});
                OnnxTensor types = OnnxTensor.createTensor(environment, new long[][] {encoding.getTypeIds()})) {
            Map<String, OnnxTensor> inputs = needsTokenTypeIds
                    ? Map.of("input_ids", ids, "attention_mask", attention, "token_type_ids", types)
                    : Map.of("input_ids", ids, "attention_mask", attention);
            try (OrtSession.Result result = session.run(inputs)) {
                float[][] tokens = ((float[][][]) result.get(0).getValue())[0];
                return meanPool(tokens, mask);
            }
        }
    }

    /** Average of the token vectors where the attention mask is 1 (padding excluded). */
    static float[] meanPool(float[][] tokens, long[] mask) {
        float[] sum = new float[tokens[0].length];
        int count = 0;
        for (int t = 0; t < tokens.length; t++) {
            if (mask[t] == 0) {
                continue;
            }
            count++;
            for (int d = 0; d < sum.length; d++) {
                sum[d] += tokens[t][d];
            }
        }
        float divisor = Math.max(count, 1);
        for (int d = 0; d < sum.length; d++) {
            sum[d] /= divisor;
        }
        return sum;
    }

    @Override
    public boolean truncates(String text) {
        return pool.call(() -> counter.encode(text).getIds().length > MAX_TOKENS);
    }

    @Override
    public void close() throws Exception {
        pool.close();
        counter.close();
        tokenizer.close();
        session.close();
    }
}
