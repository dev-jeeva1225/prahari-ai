package ai.prahari.pii;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * The server's {@link NameFinder}: starts {@link Status#LOADING}, becomes {@link Status#READY}
 * once {@link #load} has opened the model, or {@link Status#FAILED} if it could not.
 *
 * <p>Loading takes about 40 seconds on a 0.1 CPU host, so it runs once in the background after
 * startup rather than on the first request that needs it. Until then, and if it fails, every
 * {@link #find} call throws {@link NameDetectionUnavailableException}: redaction fails closed.
 *
 * <p>Chat clients resend the whole conversation on every turn, so the same message is scanned
 * again and again. Results are cached by the SHA-256 of the text; the cache holds digests and
 * positions only, never the text or the names.
 */
public final class LoadingNameFinder implements NameFinder, AutoCloseable {

    private static final int CACHE_ENTRIES = 4_096;
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);

    private final Cache<String, List<Span>> recent = Caffeine.newBuilder()
            .maximumSize(CACHE_ENTRIES)
            .expireAfterAccess(CACHE_TTL)
            .build();
    private volatile Status status = Status.LOADING;
    private volatile NameFinder model;

    /**
     * Opens the model with {@code opener} on the calling thread, checks it with one warm-up call
     * and makes it live. Call once.
     *
     * @throws IllegalStateException when the model cannot be opened or fails the warm-up call;
     *                               the status is then {@link Status#FAILED}
     */
    public void load(Callable<? extends NameFinder> opener) {
        if (status != Status.LOADING) {
            throw new IllegalStateException("Already loaded: " + status);
        }
        NameFinder opened = null;
        try {
            opened = opener.call();
            opened.find("Warm-up: Ravi Kumar wrote to Priya.");
            model = opened;
            status = Status.READY;
        } catch (Exception e) {
            status = Status.FAILED;
            closeQuietly(opened, e);
            throw new IllegalStateException("Name model failed to load", e);
        } catch (Error e) {
            // A native library that will not link, or memory running out: never stay LOADING.
            status = Status.FAILED;
            closeQuietly(opened, e);
            throw e;
        }
    }

    private static void closeQuietly(NameFinder finder, Throwable failure) {
        if (finder instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                failure.addSuppressed(e);
            }
        }
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public List<Span> find(String text) {
        NameFinder ready = model;
        if (ready == null) {
            throw new NameDetectionUnavailableException(status);
        }
        if (text == null || !hasLetter(text)) {
            return List.of();
        }
        String key = digest(text);
        List<Span> cached = recent.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        try {
            // Not recent.get(key, loader): Caffeine runs a loader inside a lock, and a virtual
            // thread waiting for inference there would pin its carrier thread.
            List<Span> found = List.copyOf(ready.find(text));
            recent.put(key, found);
            return found;
        } catch (NameDetectionUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            // Busy, timed out or failed: no names found is not an answer, so fail closed.
            throw new NameDetectionUnavailableException(Status.READY, e);
        }
    }

    /** Code points, not chars: text in supplementary letters ("𝐑𝐚𝐯𝐢") must still reach the model. */
    private static boolean hasLetter(String text) {
        return text.codePoints().anyMatch(Character::isLetter);
    }

    private static String digest(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    @Override
    public void close() throws Exception {
        if (model instanceof AutoCloseable closeable) {
            closeable.close();
        }
        recent.invalidateAll();
    }
}
