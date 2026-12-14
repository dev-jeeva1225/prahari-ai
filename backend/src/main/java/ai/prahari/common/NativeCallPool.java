package ai.prahari.common;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs native (JNI) work, such as ONNX inference and tokenization, on a few platform threads.
 *
 * <p>A virtual thread inside a native frame pins its carrier thread. On a one-CPU host that
 * would stall every other request, so the caller hands the work to this pool and waits on a
 * future, which unmounts the virtual thread. The queue is bounded: when it is full the call
 * fails fast instead of piling up work. Plain Java, so framework-free packages can use it.
 */
public final class NativeCallPool implements AutoCloseable {

    /** Thrown when the work fails, times out, is interrupted or cannot be queued. */
    public static final class NativeCallException extends RuntimeException {
        NativeCallException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final String name;
    private final Duration timeout;
    private final ThreadPoolExecutor executor;

    /**
     * @param name     thread name prefix and the label used in error messages
     * @param threads  number of platform threads
     * @param queue    queued calls allowed beyond the running ones
     * @param timeout  how long a caller waits for one call
     */
    public NativeCallPool(String name, int threads, int queue, Duration timeout) {
        this.name = name;
        this.timeout = timeout;
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queue), r -> {
                    Thread t = new Thread(r, name + "-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    /** Runs {@code work} on a pool thread and waits for it. Runtime exceptions from the work pass through. */
    public <T> T call(Callable<T> work) {
        Future<T> future;
        try {
            future = executor.submit(work);
        } catch (RejectedExecutionException e) {
            throw new NativeCallException(name + " is busy", e);
        }
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new NativeCallException(name + " was interrupted", e);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NativeCallException(name + " timed out", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new NativeCallException(name + " failed", cause);
        }
    }

    @Override
    public void close() throws InterruptedException {
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}
