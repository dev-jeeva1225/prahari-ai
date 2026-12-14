package ai.prahari.pii;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.djl.huggingface.tokenizers.jni.CharSpan;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ai.prahari.common.NativeCallPool;

/**
 * distilbert-NER (int8, about 66 MB) running in-process on ONNX Runtime: a token classifier with
 * the CoNLL-2003 labels, of which only the person labels ({@code B-PER}, {@code I-PER}) are used.
 *
 * <p>Each word takes the label of its first sub-token. Long text is cut into pieces at
 * whitespace and every piece is scanned, so nothing past the model's 512-token window goes
 * unchecked. The session is set up like the embedding model (ADR-0008): loaded natively from the
 * file path, no CPU arena or memory-pattern cache, one intra-op thread, and inference on a
 * {@link NativeCallPool} of platform threads.
 *
 * <p>Thread-safe: an ONNX session and a Hugging Face tokenizer may be used from several threads.
 */
public final class OnnxNameModel implements NameFinder, AutoCloseable {

    /** The model's input limit in tokens, including [CLS] and [SEP]. */
    static final int MAX_TOKENS = 512;
    /**
     * Characters per piece. Plain prose is about four characters per token, so a piece is
     * usually well under {@link #MAX_TOKENS}; a piece that is not is split again.
     */
    static final int PIECE_CHARS = 1_000;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /**
     * Limit for one {@link #find} call across all its pieces. A long prompt on a 0.1 CPU host
     * could otherwise hold the request for minutes; past this, the call fails and the gateway
     * answers 503 rather than send the text unchecked.
     */
    static final Duration DEADLINE = Duration.ofSeconds(20);

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;
    private final boolean needsTokenTypeIds;
    /** {@code personLabel[i]} is true when output class {@code i} is a person label. */
    private final boolean[] personLabel;
    private final NativeCallPool pool;

    private OnnxNameModel(OrtEnvironment environment, OrtSession session, HuggingFaceTokenizer tokenizer,
                          boolean[] personLabel, NativeCallPool pool) {
        this.environment = environment;
        this.session = session;
        this.tokenizer = tokenizer;
        this.needsTokenTypeIds = session.getInputNames().contains("token_type_ids");
        this.personLabel = personLabel;
        this.pool = pool;
    }

    /**
     * Loads {@code model_int8.onnx}, {@code tokenizer.json} and {@code config.json} from
     * {@code modelDir} (see scripts/fetch-name-model.sh).
     */
    public static OnnxNameModel open(Path modelDir) throws Exception {
        Path dir = modelDir.toAbsolutePath();
        Path modelFile = dir.resolve("model_int8.onnx");
        Path tokenizerFile = dir.resolve("tokenizer.json");
        Path configFile = dir.resolve("config.json");
        for (Path p : List.of(modelFile, tokenizerFile, configFile)) {
            if (!Files.isRegularFile(p)) {
                throw new IllegalStateException(p.getFileName() + " not found in " + dir
                        + " (run scripts/fetch-name-model.sh)");
            }
        }
        boolean[] personLabel = personLabels(JsonMapper.shared().readTree(configFile.toFile()));
        HuggingFaceTokenizer tokenizer = HuggingFaceTokenizer.builder()
                .optTokenizerPath(tokenizerFile)
                .optAddSpecialTokens(true)
                .optTruncation(false)
                .optPadding(false)
                .build();
        OrtEnvironment environment = OrtEnvironment.getEnvironment();
        OrtSession session;
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            session = environment.createSession(modelFile.toString(), options);
        } catch (OrtException | RuntimeException e) {
            tokenizer.close();
            throw e;
        }
        return new OnnxNameModel(environment, session, tokenizer, personLabel,
                new NativeCallPool("onnx-names", 1, 64, TIMEOUT));
    }

    /** Reads {@code id2label} and marks the person classes; fails if the model has none. */
    static boolean[] personLabels(JsonNode config) {
        JsonNode id2label = config.get("id2label");
        if (id2label == null || !id2label.isObject() || id2label.isEmpty()) {
            throw new IllegalStateException("config.json has no id2label");
        }
        boolean[] person = new boolean[id2label.size()];
        boolean any = false;
        for (var e : id2label.properties()) {
            int id = Integer.parseInt(e.getKey());
            if (id < 0 || id >= person.length) {
                throw new IllegalStateException("config.json id2label is not dense");
            }
            person[id] = e.getValue().stringValue().endsWith("-PER");
            any |= person[id];
        }
        if (!any) {
            throw new IllegalStateException("config.json has no person (-PER) label");
        }
        return person;
    }

    @Override
    public Status status() {
        return Status.READY;
    }

    @Override
    public List<Span> find(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String modelText = NameSpans.truecase(text);
        long deadline = System.nanoTime() + DEADLINE.toNanos();
        List<NameSpans.Word> words = new ArrayList<>();
        for (int[] piece : NameSpans.chunks(modelText, 0, modelText.length(), PIECE_CHARS)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Name detection took longer than " + DEADLINE.toSeconds() + " s");
            }
            if (!isBlank(modelText, piece[0], piece[1])) {
                words.addAll(pool.call(() -> label(modelText, piece[0], piece[1])));
            }
        }
        return NameSpans.spans(text, words);
    }

    private static boolean isBlank(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Labels every word in {@code text[from, to)}; splits the range when it has too many tokens. */
    private List<NameSpans.Word> label(String text, int from, int to) throws OrtException {
        String piece = text.substring(from, to);
        Encoding encoding = tokenizer.encode(piece);
        long[] ids = encoding.getIds();
        if (ids.length > MAX_TOKENS) {
            if (to - from <= 2) {
                // Cannot happen with this tokenizer (one character is at most a few tokens); never
                // skip text silently.
                throw new IllegalStateException("A " + (to - from) + "-character piece exceeds the model window");
            }
            List<NameSpans.Word> words = new ArrayList<>();
            for (int[] half : NameSpans.chunks(text, from, to, (to - from + 1) / 2)) {
                words.addAll(label(text, half[0], half[1]));
            }
            return words;
        }
        float[][] logits = infer(ids, encoding.getAttentionMask());
        return words(piece, from, encoding, logits);
    }

    private float[][] infer(long[] ids, long[] mask) throws OrtException {
        try (OnnxTensor idTensor = OnnxTensor.createTensor(environment, new long[][] {ids});
                OnnxTensor maskTensor = OnnxTensor.createTensor(environment, new long[][] {mask});
                OnnxTensor typeTensor = OnnxTensor.createTensor(environment, new long[][] {new long[ids.length]})) {
            Map<String, OnnxTensor> inputs = needsTokenTypeIds
                    ? Map.of("input_ids", idTensor, "attention_mask", maskTensor, "token_type_ids", typeTensor)
                    : Map.of("input_ids", idTensor, "attention_mask", maskTensor);
            try (OrtSession.Result result = session.run(inputs)) {
                return ((float[][][]) result.get(0).getValue())[0];
            }
        }
    }

    /**
     * One {@link NameSpans.Word} per tokenizer word, labelled by its first sub-token. The
     * tokenizer reports offsets in code points; they are converted to UTF-16 positions in the
     * whole text, so an emoji or other supplementary character before a name cannot shift it.
     */
    private List<NameSpans.Word> words(String piece, int offset, Encoding encoding, float[][] logits) {
        long[] wordIds = encoding.getWordIds();
        CharSpan[] spans = encoding.getCharTokenSpans();
        int[] utf16 = codePointToUtf16(piece);
        List<NameSpans.Word> words = new ArrayList<>();
        long currentWord = -1;
        for (int t = 0; t < wordIds.length; t++) {
            CharSpan span = spans[t];
            if (wordIds[t] < 0 || span == null) {
                continue; // [CLS], [SEP]
            }
            int start = offset + utf16[span.getStart()];
            int end = offset + utf16[span.getEnd()];
            if (wordIds[t] == currentWord) {
                NameSpans.Word last = words.removeLast();
                words.add(new NameSpans.Word(last.start(), Math.max(last.end(), end), last.person()));
            } else {
                currentWord = wordIds[t];
                words.add(new NameSpans.Word(start, end, personLabel[argmax(logits[t])]));
            }
        }
        return words;
    }

    /** {@code result[cp]} is the UTF-16 index of code point {@code cp}; one extra entry for the end. */
    static int[] codePointToUtf16(String s) {
        int[] out = new int[s.codePointCount(0, s.length()) + 1];
        int cp = 0;
        for (int i = 0; i < s.length(); i += Character.charCount(s.codePointAt(i))) {
            out[cp++] = i;
        }
        out[cp] = s.length();
        return out;
    }

    private static int argmax(float[] scores) {
        int best = 0;
        for (int i = 1; i < scores.length; i++) {
            if (scores[i] > scores[best]) {
                best = i;
            }
        }
        return best;
    }

    @Override
    public void close() throws Exception {
        pool.close();
        tokenizer.close();
        session.close();
    }
}
