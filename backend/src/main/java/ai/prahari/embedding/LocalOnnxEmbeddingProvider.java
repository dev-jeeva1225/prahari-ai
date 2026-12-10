package ai.prahari.embedding;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.transformers.TransformersEmbeddingModel;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;

/**
 * all-MiniLM-L6-v2 (384 dimensions) running in-process on ONNX Runtime via Spring AI.
 * No API quota and no network call per request; the model files are fetched once and cached
 * on disk (the Docker image pre-fetches them at build time).
 *
 * <p>Inference and tokenization are native (JNI) calls, and a virtual thread inside a native
 * frame pins its carrier thread. On a one-CPU host that would stall every other request, so
 * the native work runs on a small pool of platform threads and the caller waits on a future,
 * which unmounts the virtual thread. The queue is bounded: when it is full the call fails fast
 * and the gateway skips the cache instead of piling up work.
 */
public class LocalOnnxEmbeddingProvider implements EmbeddingProvider, AutoCloseable {

    /** The model's input limit in tokens, including the [CLS] and [SEP] special tokens. */
    static final int MAX_TOKENS = 128;
    private static final long TIMEOUT_MS = 10_000;
    private static final Pattern ROUGH_TOKEN = Pattern.compile("\\p{L}+|\\p{N}+|[^\\s\\p{L}\\p{N}]");

    private final TransformersEmbeddingModel model;
    /** Untruncated tokenizer for counting, or null when tokenizer.json is not on disk. */
    private final HuggingFaceTokenizer counter;
    private final ThreadPoolExecutor executor;

    public LocalOnnxEmbeddingProvider(String resourceCacheDir, String modelDir) throws Exception {
        this.model = new TransformersEmbeddingModel();
        this.model.setResourceCacheDirectory(resourceCacheDir);
        Path dir = Path.of(modelDir).toAbsolutePath();
        HuggingFaceTokenizer tokenizer = null;
        if (Files.isRegularFile(dir.resolve("model.onnx"))) {
            // Pre-fetched files: no network access at startup.
            this.model.setModelResource("file:" + dir.resolve("model.onnx"));
            this.model.setTokenizerResource("file:" + dir.resolve("tokenizer.json"));
            tokenizer = HuggingFaceTokenizer.builder()
                    .optTokenizerPath(dir.resolve("tokenizer.json"))
                    .optTruncation(false)
                    .optPadding(false)
                    .build();
        }
        this.counter = tokenizer;
        this.model.afterPropertiesSet();
        int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors()));
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(256), r -> {
                    Thread t = new Thread(r, "onnx-embed-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public String name() {
        return "local-minilm";
    }

    @Override
    public float[] embed(String text) {
        return onPlatformThread(() -> {
            float[] v = model.embed(text);
            HashingEmbeddingProvider.normalize(v);
            return v;
        });
    }

    @Override
    public boolean truncates(String text) {
        if (counter == null) {
            // Every rough token is at least one word piece, so this never over-reports.
            Matcher m = ROUGH_TOKEN.matcher(text);
            int count = 2;
            while (m.find()) {
                if (++count > MAX_TOKENS) {
                    return true;
                }
            }
            return false;
        }
        return onPlatformThread(() -> counter.encode(text).getIds().length > MAX_TOKENS);
    }

    private <T> T onPlatformThread(Callable<T> work) {
        Future<T> future = executor.submit(work);
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while embedding", e);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException("Embedding timed out", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof RuntimeException re ? re : new IllegalStateException("Embedding failed", cause);
        }
    }

    @Override
    public void close() throws Exception {
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        if (counter != null) {
            counter.close();
        }
        model.close();
    }
}
