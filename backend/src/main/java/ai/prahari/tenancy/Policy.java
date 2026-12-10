package ai.prahari.tenancy;

import java.util.Set;
import java.util.UUID;

import ai.prahari.pii.PiiType;

/** Gateway behaviour attached to an API key. */
public record Policy(
        UUID id,
        UUID tenantId,
        String name,
        PiiMode piiMode,
        Set<PiiType> piiTypes,
        boolean cacheEnabled,
        boolean semanticCacheEnabled,
        double similarityThreshold,
        int cacheTtlSeconds,
        Set<String> allowedModels,
        int rpmLimit,
        int tpmLimit,
        boolean storeContent) {

    public enum PiiMode {
        REDACT, BLOCK, ALLOW
    }

    public boolean allowsModel(String alias) {
        return allowedModels.isEmpty() || allowedModels.contains(alias);
    }
}
