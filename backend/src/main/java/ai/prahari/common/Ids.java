package ai.prahari.common;

import java.util.UUID;

import com.github.f4b6a3.uuid.UuidCreator;

/** Time-ordered UUIDv7 identifiers (PostgreSQL 16 has no native generator). */
public final class Ids {

    private Ids() {
    }

    public static UUID newId() {
        return UuidCreator.getTimeOrderedEpoch();
    }

    /** Short request identifier returned to callers in {@code x-prahari-request-id}. */
    public static String newRequestId() {
        return "req_" + newId().toString().replace("-", "");
    }
}
