package ai.prahari.tenancy;

import java.util.UUID;

/** The authenticated caller of the gateway: which key, which tenant, which policy. */
public record ApiKeyPrincipal(UUID keyId, UUID tenantId, String keyPrefix, String keyName, Policy policy) {
}
