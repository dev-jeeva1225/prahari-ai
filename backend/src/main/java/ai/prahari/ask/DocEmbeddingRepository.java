package ai.prahari.ask;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Stored documentation embeddings, keyed by embedding model and a hash of the embedded text. */
@Repository
class DocEmbeddingRepository {

    private final JdbcClient jdbc;

    DocEmbeddingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<String, float[]> load(String model) {
        Map<String, float[]> out = new HashMap<>();
        jdbc.sql("SELECT text_hash, embedding::text AS embedding FROM doc_embeddings WHERE model = ?")
                .param(model)
                .query((rs, n) -> out.put(rs.getString("text_hash"), parse(rs.getString("embedding"))))
                .list();
        return out;
    }

    void save(String model, String textHash, float[] embedding) {
        jdbc.sql("INSERT INTO doc_embeddings (model, text_hash, embedding) VALUES (?, ?, ?::vector) ON CONFLICT DO NOTHING")
                .params(model, textHash, format(embedding))
                .update();
    }

    int delete(String model, Collection<String> textHashes) {
        int deleted = 0;
        for (String hash : textHashes) {
            deleted += jdbc.sql("DELETE FROM doc_embeddings WHERE model = ? AND text_hash = ?").params(model, hash).update();
        }
        return deleted;
    }

    static String format(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    static float[] parse(String literal) {
        String[] parts = literal.substring(1, literal.length() - 1).split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            v[i] = Float.parseFloat(parts[i]);
        }
        return v;
    }
}
