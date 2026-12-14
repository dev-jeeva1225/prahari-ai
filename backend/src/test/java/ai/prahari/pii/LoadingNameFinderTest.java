package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class LoadingNameFinderTest {

    @Test
    void failsClosedUntilTheModelIsLoaded() {
        LoadingNameFinder finder = new LoadingNameFinder();
        assertThat(finder.status()).isEqualTo(NameFinder.Status.LOADING);
        assertThatThrownBy(() -> finder.find("Ravi Kumar"))
                .isInstanceOfSatisfying(NameDetectionUnavailableException.class,
                        e -> assertThat(e.status()).isEqualTo(NameFinder.Status.LOADING));
    }

    @Test
    void findsNamesOnceLoadedAndCachesRepeatedText() {
        FakeNameFinder model = new FakeNameFinder("Ravi");
        LoadingNameFinder finder = new LoadingNameFinder();
        finder.load(() -> model);
        int afterWarmUp = model.calls.get();

        assertThat(finder.status()).isEqualTo(NameFinder.Status.READY);
        assertThat(finder.find("Hi Ravi")).containsExactly(new NameFinder.Span(3, 7));
        assertThat(finder.find("Hi Ravi")).containsExactly(new NameFinder.Span(3, 7));
        assertThat(model.calls.get() - afterWarmUp).isEqualTo(1);
    }

    @Test
    void textWithoutLettersNeverReachesTheModel() {
        FakeNameFinder model = new FakeNameFinder("Ravi");
        LoadingNameFinder finder = new LoadingNameFinder();
        finder.load(() -> model);
        int afterWarmUp = model.calls.get();

        assertThat(finder.find("12345 -- 678")).isEmpty();
        assertThat(finder.find(null)).isEmpty();
        assertThat(model.calls.get()).isEqualTo(afterWarmUp);
    }

    @Test
    void aFailedLoadIsFinalAndClosesWhatWasOpened() {
        FakeNameFinder broken = new FakeNameFinder() {
            @Override
            public List<Span> find(String text) {
                throw new IllegalStateException("bad model");
            }
        };
        LoadingNameFinder finder = new LoadingNameFinder();

        assertThatThrownBy(() -> finder.load(() -> broken)).isInstanceOf(IllegalStateException.class);
        assertThat(finder.status()).isEqualTo(NameFinder.Status.FAILED);
        assertThat(broken.closed).isTrue();
        assertThatThrownBy(() -> finder.find("Ravi")).isInstanceOf(NameDetectionUnavailableException.class);
        assertThatThrownBy(() -> finder.load(FakeNameFinder::new)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aFailingCallIsReportedAsUnavailableNotAsNoNames() {
        boolean[] fail = {false};
        FakeNameFinder flaky = new FakeNameFinder("Ravi") {
            @Override
            public List<Span> find(String text) {
                if (fail[0]) {
                    throw new IllegalStateException("onnx-names timed out");
                }
                return super.find(text);
            }
        };
        LoadingNameFinder finder = new LoadingNameFinder();
        finder.load(() -> flaky);
        fail[0] = true;

        assertThatThrownBy(() -> finder.find("Ravi again"))
                .isInstanceOfSatisfying(NameDetectionUnavailableException.class,
                        e -> assertThat(e.status()).isEqualTo(NameFinder.Status.READY));
    }

    @Test
    void closeClosesTheModel() throws Exception {
        FakeNameFinder model = new FakeNameFinder();
        LoadingNameFinder finder = new LoadingNameFinder();
        finder.load(() -> model);
        finder.close();
        assertThat(model.closed).isTrue();
    }

    @Test
    void anErrorWhileLoadingIsAFailureNotAnEndlessLoad() {
        LoadingNameFinder finder = new LoadingNameFinder();
        assertThatThrownBy(() -> finder.load(() -> {
            throw new UnsatisfiedLinkError("no onnxruntime");
        })).isInstanceOf(UnsatisfiedLinkError.class);
        assertThat(finder.status()).isEqualTo(NameFinder.Status.FAILED);
    }

    @Test
    void textInSupplementaryLettersStillReachesTheModel() {
        FakeNameFinder model = new FakeNameFinder();
        LoadingNameFinder finder = new LoadingNameFinder();
        finder.load(() -> model);
        int afterWarmUp = model.calls.get();

        finder.find("\uD835\uDC11\uD835\uDC1A\uD835\uDC2F\uD835\uDC22"); // "Ravi" in mathematical bold
        assertThat(model.calls.get()).isEqualTo(afterWarmUp + 1);
    }
}
