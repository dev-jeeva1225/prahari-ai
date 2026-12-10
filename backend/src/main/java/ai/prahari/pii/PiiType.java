package ai.prahari.pii;

/**
 * Personal data types Prahari detects. Order matters: when two detectors match the same
 * span with the same length, the type declared first wins.
 */
public enum PiiType {
    EMAIL,
    AADHAAR,
    PAN,
    CARD,
    UPI,
    IFSC,
    PHONE
}
