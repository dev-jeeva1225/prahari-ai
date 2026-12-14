package ai.prahari.pii;

/**
 * Personal data types Prahari detects. Order matters: when two detectors match the same
 * span with the same length, the type declared first wins. {@link #ACCOUNT} comes early because
 * it only matches a number the text itself calls an account, which is stronger evidence than
 * the shape of the digits (a 12-digit account number can also pass the Aadhaar checksum).
 *
 * <p>Type names are at most seven letters: {@link StreamingRestorer} and
 * {@link RedactionSession#MAX_PLACEHOLDER_LENGTH} rely on that bound.
 */
public enum PiiType {
    EMAIL,
    ACCOUNT,
    AADHAAR,
    PAN,
    CARD,
    UPI,
    IFSC,
    PHONE,
    ADDRESS,
    /** Terms from the policy's own deny-list, such as an internal project or client name. */
    CUSTOM
}
