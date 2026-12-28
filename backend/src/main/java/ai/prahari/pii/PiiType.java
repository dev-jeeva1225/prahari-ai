package ai.prahari.pii;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Personal data types Prahari detects. Order matters: when two detectors match the same
 * span with the same length, the type declared first wins. {@link #ACCOUNT} comes early because
 * it only matches a number the text itself calls an account, which is stronger evidence than
 * the shape of the digits (a 12-digit account number can also pass the Aadhaar checksum).
 *
 * <p>{@link #SECRET} and {@link #PERSON} are opt-in: a policy masks them only when it lists them.
 * Every other type is in {@link #STANDARD}.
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
    CUSTOM,
    /**
     * Credentials: API keys, access tokens, JWTs, private keys and passwords
     * ({@link SecretDetector}, ADR-0017). Found by rules, but opt-in, so policies written before
     * it existed keep their behaviour and still count as full policies.
     */
    SECRET,
    /**
     * Person names, found by a small NER model ({@link NameFinder}). Settled after every other
     * type: any rule match wins an overlap, and the rest of the name is still masked. Needs the
     * model, which is off unless the operator turns it on, so it is not in {@link #STANDARD}.
     */
    PERSON;

    /**
     * The personal-data types every policy starts with: all types except the opt-in
     * {@link #SECRET} and {@link #PERSON}. They need no model, so a policy that redacts all of
     * them counts as a full policy, and stored text is scrubbed of them.
     */
    public static final Set<PiiType> STANDARD =
            Collections.unmodifiableSet(EnumSet.complementOf(EnumSet.of(SECRET, PERSON)));
}
