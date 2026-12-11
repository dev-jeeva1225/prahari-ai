package ai.prahari.gateway;

import ai.prahari.tenancy.Policy;

/**
 * Per-request options a client may set through headers. They can only make behaviour stricter
 * than the key's policy, never looser.
 *
 * @param noStore      {@code x-prahari-cache-control: no-store}: skip cache read and write
 * @param piiMode      {@code x-prahari-pii-mode}: requested PII mode, or null
 * @param showRedacted {@code x-prahari-show-redacted: true}: return the last user message as it
 *                     was sent to the provider, after masking, in {@code x-prahari-redacted-prompt}
 */
public record ClientOptions(boolean noStore, Policy.PiiMode piiMode, boolean showRedacted) {

    public static final ClientOptions DEFAULT = new ClientOptions(false, null, false);

    public ClientOptions(boolean noStore, Policy.PiiMode piiMode) {
        this(noStore, piiMode, false);
    }
}
