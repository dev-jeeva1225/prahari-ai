package ai.prahari.gateway;

import ai.prahari.tenancy.Policy;

/**
 * Per-request options a client may set through headers. They can only make behaviour stricter
 * than the key's policy, never looser.
 *
 * @param noStore     {@code x-prahari-cache-control: no-store}: skip cache read and write
 * @param piiMode     {@code x-prahari-pii-mode}: requested PII mode, or null
 */
public record ClientOptions(boolean noStore, Policy.PiiMode piiMode) {

    public static final ClientOptions DEFAULT = new ClientOptions(false, null);
}
