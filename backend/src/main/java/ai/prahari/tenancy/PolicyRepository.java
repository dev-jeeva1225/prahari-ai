package ai.prahari.tenancy;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ai.prahari.common.Ids;
import ai.prahari.guard.OutputRules;
import ai.prahari.pii.PiiType;

@Repository
public class PolicyRepository {

    private static final String COLUMNS = """
            id, tenant_id, name, pii_mode, pii_types, cache_enabled, semantic_cache_enabled,
            similarity_threshold, cache_ttl_seconds, allowed_models, rpm_limit, tpm_limit, store_content, pii_custom_terms,
            output_banned_terms, output_action, output_replacement""";

    private final JdbcClient jdbc;

    public PolicyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Policy> findById(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM policies WHERE tenant_id = ? AND id = ?")
                .params(tenantId, id)
                .query(PolicyRepository::map)
                .optional();
    }

    public List<Policy> findAll(UUID tenantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM policies WHERE tenant_id = ? ORDER BY name")
                .param(tenantId)
                .query(PolicyRepository::map)
                .list();
    }

    public Policy insert(Policy p) {
        UUID id = p.id() != null ? p.id() : Ids.newId();
        jdbc.sql("""
                INSERT INTO policies (id, tenant_id, name, pii_mode, pii_types, cache_enabled, semantic_cache_enabled,
                    similarity_threshold, cache_ttl_seconds, allowed_models, rpm_limit, tpm_limit, store_content,
                    pii_custom_terms, output_banned_terms, output_action, output_replacement)
                VALUES (?, ?, ?, ?, ?::text[], ?, ?, ?, ?, ?::text[], ?, ?, ?, ?::text[], ?::text[], ?, ?)""")
                .params(id, p.tenantId(), p.name(), p.piiMode().name(), toPgArray(p.piiTypes().stream().map(Enum::name).toList()),
                        p.cacheEnabled(), p.semanticCacheEnabled(), p.similarityThreshold(), p.cacheTtlSeconds(),
                        toPgArray(List.copyOf(p.allowedModels())), p.rpmLimit(), p.tpmLimit(), p.storeContent(),
                        toPgArray(p.customTerms()), toPgArray(p.outputRules().bannedTerms()),
                        p.outputRules().action().name(), p.outputRules().replacement())
                .update();
        return findById(p.tenantId(), id).orElseThrow();
    }

    public boolean update(Policy p) {
        return jdbc.sql("""
                UPDATE policies SET name = ?, pii_mode = ?, pii_types = ?::text[], cache_enabled = ?,
                    semantic_cache_enabled = ?, similarity_threshold = ?, cache_ttl_seconds = ?,
                    allowed_models = ?::text[], rpm_limit = ?, tpm_limit = ?, store_content = ?,
                    pii_custom_terms = ?::text[], output_banned_terms = ?::text[], output_action = ?,
                    output_replacement = ?, updated_at = now()
                WHERE tenant_id = ? AND id = ?""")
                .params(p.name(), p.piiMode().name(), toPgArray(p.piiTypes().stream().map(Enum::name).toList()),
                        p.cacheEnabled(), p.semanticCacheEnabled(), p.similarityThreshold(), p.cacheTtlSeconds(),
                        toPgArray(List.copyOf(p.allowedModels())), p.rpmLimit(), p.tpmLimit(), p.storeContent(),
                        toPgArray(p.customTerms()), toPgArray(p.outputRules().bannedTerms()),
                        p.outputRules().action().name(), p.outputRules().replacement(), p.tenantId(), p.id())
                .update() == 1;
    }

    static Policy map(ResultSet rs, int row) throws SQLException {
        Set<PiiType> types = EnumSet.noneOf(PiiType.class);
        for (String t : stringArray(rs.getArray("pii_types"))) {
            types.add(PiiType.valueOf(t));
        }
        return new Policy(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("name"),
                Policy.PiiMode.valueOf(rs.getString("pii_mode")),
                types,
                rs.getBoolean("cache_enabled"),
                rs.getBoolean("semantic_cache_enabled"),
                rs.getDouble("similarity_threshold"),
                rs.getInt("cache_ttl_seconds"),
                new LinkedHashSet<>(Arrays.asList(stringArray(rs.getArray("allowed_models")))),
                rs.getInt("rpm_limit"),
                rs.getInt("tpm_limit"),
                rs.getBoolean("store_content"),
                List.of(stringArray(rs.getArray("pii_custom_terms"))),
                new OutputRules(List.of(stringArray(rs.getArray("output_banned_terms"))),
                        OutputRules.Action.valueOf(rs.getString("output_action")), rs.getString("output_replacement")));
    }

    private static String[] stringArray(Array array) throws SQLException {
        return array == null ? new String[0] : (String[]) array.getArray();
    }

    /** Formats a list as a PostgreSQL array literal, quoting each element. */
    static String toPgArray(List<String> values) {
        return values.stream()
                .map(v -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                .collect(Collectors.joining(",", "{", "}"));
    }
}
