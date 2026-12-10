package ai.prahari.admin.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;

/**
 * Server-side state that makes stateless session tokens revocable.
 *
 * <p>Each token carries the user's {@code token_version}. Bumping the version (logout, password
 * change) invalidates every token issued before it. Role and tenant status are read from the
 * database too, so demoting a user or suspending a tenant takes effect without waiting for the
 * token to expire. Lookups are cached for a few seconds to keep the hot path cheap; this instance
 * sees its own revocations at once, other instances within {@link #CACHE_TTL}.
 */
@Service
public class UserSessions {

    static final Duration CACHE_TTL = Duration.ofSeconds(10);

    /** The current server-side view of a user. */
    public record UserState(UUID userId, UUID tenantId, String email, AdminPrincipal.Role role, int tokenVersion,
                            boolean tenantActive) {
    }

    private final JdbcClient jdbc;
    private final LoadingCache<UUID, Optional<UserState>> cache;

    public UserSessions(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.cache = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(CACHE_TTL).build(this::load);
    }

    public Optional<UserState> current(UUID userId) {
        return cache.get(userId);
    }

    /** Revokes every session of this user issued so far. */
    public void revokeAll(UUID userId) {
        jdbc.sql("UPDATE users SET token_version = token_version + 1, updated_at = now() WHERE id = ?")
                .param(userId)
                .update();
        cache.invalidate(userId);
    }

    private Optional<UserState> load(UUID userId) {
        return jdbc.sql("""
                SELECT u.id, u.tenant_id, u.email, u.role, u.token_version, t.status = 'ACTIVE'
                FROM users u JOIN tenants t ON t.id = u.tenant_id WHERE u.id = ?""")
                .param(userId)
                .query((rs, i) -> new UserState(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), AdminPrincipal.Role.valueOf(rs.getString(4)), rs.getInt(5), rs.getBoolean(6)))
                .optional();
    }
}
