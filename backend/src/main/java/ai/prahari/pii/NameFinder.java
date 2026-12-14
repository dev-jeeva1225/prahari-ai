package ai.prahari.pii;

import java.util.List;

/**
 * Finds person names in free text. Names have no fixed shape or checksum, so unlike the other
 * detectors this one is a model ({@link OnnxNameModel}); {@link LoadingNameFinder} wraps it with
 * background loading and a small result cache.
 *
 * <p>Redaction fails closed: when a policy asks for {@link PiiType#PERSON} and no model is
 * ready, {@link #find(String)} throws {@link NameDetectionUnavailableException} instead of letting
 * names through unmasked.
 */
public interface NameFinder {

    /** Where the model is in its life. Only {@link #READY} finds names. */
    enum Status {
        /** Name detection is turned off on this server. */
        OFF,
        /** The model is loading in the background. */
        LOADING,
        /** The model is loaded and answering. */
        READY,
        /** The model could not be loaded; the server log says why. */
        FAILED
    }

    /** A person name at {@code [start, end)} of the text, in UTF-16 positions. */
    record Span(int start, int end) {
        public Span {
            if (start < 0 || end <= start) {
                throw new IllegalArgumentException("Invalid span " + start + ".." + end);
            }
        }
    }

    /** A finder for servers with name detection turned off: every {@link #find} call fails. */
    NameFinder OFF = new NameFinder() {
        @Override
        public Status status() {
            return Status.OFF;
        }

        @Override
        public List<Span> find(String text) {
            throw new NameDetectionUnavailableException(Status.OFF);
        }
    };

    Status status();

    /**
     * Person names in {@code text}, ordered by position and never overlapping.
     *
     * @throws NameDetectionUnavailableException when the model is not ready, busy or failed
     */
    List<Span> find(String text);
}
