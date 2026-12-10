package ai.prahari.admin.auth;

import java.util.UUID;

/** A signed-in dashboard user. */
public record AdminPrincipal(UUID userId, UUID tenantId, String email, Role role) {

    public enum Role {
        OWNER, ADMIN, VIEWER
    }

    public boolean canWrite() {
        return role != Role.VIEWER;
    }
}
