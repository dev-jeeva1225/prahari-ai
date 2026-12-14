package ai.prahari.ask;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** The documentation chunks bundled into the application, in document order. */
public final class DocsCorpus {

    /** Written by {@code scripts/build-docs-bundle.py}; CI fails when it is out of date. */
    public static final String RESOURCE = "ask/docs-chunks.jsonl";

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private final List<DocChunk> chunks;

    public DocsCorpus(List<DocChunk> chunks) {
        this.chunks = List.copyOf(chunks);
    }

    public static DocsCorpus fromClasspath() {
        InputStream in = DocsCorpus.class.getClassLoader().getResourceAsStream(RESOURCE);
        if (in == null) {
            throw new IllegalStateException(RESOURCE + " is missing: run python3 scripts/build-docs-bundle.py");
        }
        try (in) {
            return read(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static DocsCorpus read(InputStream in) throws IOException {
        List<DocChunk> chunks = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        for (String line = reader.readLine(); line != null; line = reader.readLine()) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode row = MAPPER.readTree(line);
            List<String> headings = new ArrayList<>();
            row.get("headings").forEach(h -> headings.add(h.stringValue()));
            chunks.add(new DocChunk(row.get("id").stringValue(), row.get("path").stringValue(),
                    row.get("title").stringValue(), headings, row.get("anchor").stringValue(),
                    row.get("text").stringValue()));
        }
        return new DocsCorpus(chunks);
    }

    public List<DocChunk> chunks() {
        return chunks;
    }

    public int size() {
        return chunks.size();
    }

    public DocChunk get(int ordinal) {
        return chunks.get(ordinal);
    }
}
