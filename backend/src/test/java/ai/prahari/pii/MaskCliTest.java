package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MaskCliTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String stdin, String... args) {
        return MaskCli.run(args, new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void masksPersonalDataAndSecretsByDefaultAndNeverPrintsValuesInTheSummary() {
        assertThat(run("PAN ABCPE1234F, password=Rain@2020 ₹500\n", "--summary")).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("PAN [PAN_1], password=[SECRET_1] ₹500\n");
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("PAN=1", "SECRET=1").doesNotContain("ABCPE", "Rain");
    }

    @Test
    void typesAndDenyListCanBeChosen() {
        assertThat(run("Orion PAN ABCPE1234F password=Rain@2020", "--types", "standard", "--deny", "Orion")).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("[CUSTOM_1] PAN [PAN_1] password=Rain@2020");
    }

    @Test
    void readsAndWritesFiles(@TempDir Path dir) throws Exception {
        Path in = Files.writeString(dir.resolve("in.txt"), "mail asha@example.com");
        Path to = dir.resolve("out.txt");
        assertThat(run("", "--input", in.toString(), "--output", to.toString())).isZero();
        assertThat(to).hasContent("mail [EMAIL_1]");
        assertThat(run("", "--input", dir.resolve("missing").toString())).isEqualTo(1);
    }

    @Test
    void badOptionsExplainTheUsage() {
        assertThat(run("", "--nope")).isEqualTo(2);
        assertThat(run("", "--types")).isEqualTo(2);
        assertThat(run("", "--types", "PERSON")).isEqualTo(2);
        assertThat(run("", "--types", "WHAT")).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Usage: mask", "PERSON needs the name model");
    }
}
