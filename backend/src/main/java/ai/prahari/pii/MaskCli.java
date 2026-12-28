package ai.prahari.pii;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Masks text from the command line with the same {@link RedactionSession} the gateway uses, and
 * nothing else: no server, database, network or library. For evaluation and quick checks; see
 * {@code benchmark/README.md}.
 *
 * <p>Reads standard input and writes standard output, or the files given with {@code --input} and
 * {@code --output}. By default it masks every rule-based type, which is a policy with
 * {@link PiiType#STANDARD} and {@link PiiType#SECRET}; {@code --types} picks others. A summary of
 * masked types and counts, never values, goes to standard error with {@code --summary}.
 */
public final class MaskCli {

    static final String USAGE = "Usage: mask [--input FILE] [--output FILE] [--types STANDARD,SECRET,...] "
            + "[--deny TERM]... [--summary]";

    private MaskCli() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.in, System.out, System.err));
    }

    static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        Path input = null;
        Path output = null;
        Set<PiiType> types = EnumSet.copyOf(PiiType.STANDARD);
        types.add(PiiType.SECRET);
        List<String> terms = new ArrayList<>();
        boolean summary = false;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--input" -> input = Path.of(value(args, ++i));
                    case "--output" -> output = Path.of(value(args, ++i));
                    case "--types" -> types = parseTypes(value(args, ++i));
                    case "--deny" -> terms.add(value(args, ++i));
                    case "--summary" -> summary = true;
                    default -> throw new IllegalArgumentException("Unknown option " + args[i]);
                }
            }
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.println(USAGE);
            return 2;
        }
        try {
            byte[] raw = input == null ? in.readAllBytes() : Files.readAllBytes(input);
            RedactionSession session = new RedactionSession(types, terms, NameFinder.OFF);
            byte[] masked = session.redact(new String(raw, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            if (output == null) {
                out.write(masked);
                out.flush();
            } else {
                Files.write(output, masked);
            }
            if (summary) {
                err.println("masked: " + session.counts());
            }
            return 0;
        } catch (IOException e) {
            err.println("Cannot read or write: " + e.getMessage());
            return 1;
        }
    }

    private static String value(String[] args, int i) {
        if (i >= args.length) {
            throw new IllegalArgumentException("Missing value for " + args[i - 1]);
        }
        return args[i];
    }

    private static Set<PiiType> parseTypes(String list) {
        Set<PiiType> types = EnumSet.noneOf(PiiType.class);
        for (String name : list.split(",")) {
            String type = name.strip().toUpperCase(Locale.ROOT);
            if (type.equals("STANDARD")) {
                types.addAll(PiiType.STANDARD);
            } else {
                types.add(PiiType.valueOf(type));
            }
        }
        if (types.contains(PiiType.PERSON)) {
            throw new IllegalArgumentException("PERSON needs the name model, which only the gateway loads");
        }
        return types;
    }
}
