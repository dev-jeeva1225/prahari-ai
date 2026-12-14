package ai.prahari.pii;

/**
 * A policy asks for {@link PiiType#PERSON} but names cannot be found right now: detection is off,
 * the model is still loading or failed to load, or one inference call failed or timed out. The
 * gateway rejects the request rather than send names upstream unmasked.
 */
public final class NameDetectionUnavailableException extends RuntimeException {

    private final NameFinder.Status status;

    public NameDetectionUnavailableException(NameFinder.Status status) {
        this(status, null);
    }

    public NameDetectionUnavailableException(NameFinder.Status status, Throwable cause) {
        super("Name detection unavailable (" + status + ")", cause);
        this.status = status;
    }

    /** The finder's status when the call failed; {@link NameFinder.Status#READY} means one call failed. */
    public NameFinder.Status status() {
        return status;
    }
}
