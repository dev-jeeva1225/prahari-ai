package ai.prahari.tenancy;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import ai.prahari.guard.OutputRules;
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
        boolean storeContent,
        List<String> customTerms,
        OutputRules outputRules) {

    public Policy {
        customTerms = customTerms == null ? List.of() : List.copyOf(customTerms);
        outputRules = outputRules == null ? OutputRules.NONE : outputRules;
    }

    /** A policy without an output guard. */
    public Policy(UUID id, UUID tenantId, String name, PiiMode piiMode, Set<PiiType> piiTypes, boolean cacheEnabled,
                  boolean semanticCacheEnabled, double similarityThreshold, int cacheTtlSeconds, Set<String> allowedModels,
                  int rpmLimit, int tpmLimit, boolean storeContent, List<String> customTerms) {
        this(id, tenantId, name, piiMode, piiTypes, cacheEnabled, semanticCacheEnabled, similarityThreshold,
                cacheTtlSeconds, allowedModels, rpmLimit, tpmLimit, storeContent, customTerms, OutputRules.NONE);
    }

    public enum PiiMode {
        REDACT, BLOCK, ALLOW
    }

    public boolean allowsModel(String alias) {
        return allowedModels.isEmpty() || allowedModels.contains(alias);
    }
}
