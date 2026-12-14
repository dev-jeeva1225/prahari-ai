package ai.prahari.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class NativeCallPoolTest {

    @Test
    void returnsTheResultFromAPlatformThread() throws Exception {
        try (NativeCallPool pool = new NativeCallPool("test", 1, 1, Duration.ofSeconds(5))) {
            assertThat(pool.call(() -> Thread.currentThread().isVirtual())).isFalse();
            assertThat(pool.call(() -> Thread.currentThread().getName())).startsWith("test-");
        }
    }

    @Test
    void runtimeExceptionsPassThroughAndCheckedOnesAreWrapped() throws Exception {
        try (NativeCallPool pool = new NativeCallPool("test", 1, 1, Duration.ofSeconds(5))) {
            assertThatThrownBy(() -> pool.call(() -> {
                throw new IllegalArgumentException("bad input");
            })).isInstanceOf(IllegalArgumentException.class).hasMessage("bad input");
            assertThatThrownBy(() -> pool.call(() -> {
                throw new IOException("disk");
            })).isInstanceOf(NativeCallPool.NativeCallException.class).hasCauseInstanceOf(IOException.class);
        }
    }

    @Test
    void aCallerStopsWaitingAfterTheTimeout() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (NativeCallPool pool = new NativeCallPool("test", 1, 1, Duration.ofMillis(100))) {
            assertThatThrownBy(() -> pool.call(() -> release.await(5, TimeUnit.SECONDS)))
                    .isInstanceOf(NativeCallPool.NativeCallException.class)
                    .hasMessage("test timed out");
            release.countDown();
        }
    }

    @Test
    void workIsRejectedWhenThreadAndQueueAreFull() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (NativeCallPool pool = new NativeCallPool("test", 1, 1, Duration.ofSeconds(5))) {
            Thread first = Thread.ofVirtual().start(() -> pool.call(() -> {
                running.countDown();
                return release.await(5, TimeUnit.SECONDS);
            }));
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            Thread queued = Thread.ofVirtual().start(() -> pool.call(() -> true));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (queued.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
                Thread.onSpinWait(); // the second call is queued once its caller waits on the future
            }
            assertThatThrownBy(() -> pool.call(() -> true))
                    .isInstanceOf(NativeCallPool.NativeCallException.class)
                    .hasMessage("test is busy");
            release.countDown();
            first.join();
            queued.join();
        }
    }
}
