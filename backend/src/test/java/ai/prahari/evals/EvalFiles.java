package ai.prahari.evals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Locates the repository's evals/ directory and reads JSONL datasets from it. */
final class EvalFiles {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private EvalFiles() {
    }

    /** evals/ lives next to backend/; tests run with backend/ as the working directory. */
    static Path evalsDir() {
        Path candidate = Path.of("..", "evals").toAbsolutePath().normalize();
        if (!Files.isDirectory(candidate)) {
            throw new IllegalStateException("evals/ directory not found at " + candidate);
        }
        return candidate;
    }

    static List<JsonNode> readJsonl(Path file) throws IOException {
        List<JsonNode> rows = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                rows.add(MAPPER.readTree(line));
            }
        }
        return rows;
    }

    static void writeReport(String name, String markdown) throws IOException {
        Path out = evalsDir().resolve("results").resolve(name);
        Files.createDirectories(out.getParent());
        Files.writeString(out, markdown, StandardCharsets.UTF_8);
    }

    static String pct(double v) {
        return String.format("%.1f%%", v * 100);
    }
}
