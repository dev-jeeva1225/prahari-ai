package ai.prahari.ask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import ai.prahari.embedding.EmbeddingProvider;
import ai.prahari.embedding.HashingEmbeddingProvider;

class DocsSearchTest {

    private static DocsCorpus corpus;
    private static DocsSearch search;

    @BeforeAll
    static void build() {
        corpus = DocsCorpus.fromClasspath();
        search = DocsSearch.embedAll(corpus, new HashingEmbeddingProvider());
    }

    @Test
    void bundleHasUniqueChunksWithSourcesAndAnchors() {
        assertThat(corpus.size()).isGreaterThan(300);
        Set<String> ids = new HashSet<>();
        for (DocChunk c : corpus.chunks()) {
            assertThat(ids.add(c.id())).as("duplicate id %s", c.id()).isTrue();
            assertThat(c.path()).endsWith(".md");
            assertThat(c.anchor()).isNotBlank().doesNotContain(" ");
            assertThat(c.text()).isNotBlank();
        }
        assertThat(corpus.chunks()).anyMatch(c -> c.path().equals("docs/ARCHITECTURE.md"));
        assertThat(corpus.chunks()).noneMatch(c -> c.path().equals("docs/PLAN.md") || c.path().equals("CLAUDE.md"));
    }

    @Test
    void keywordsFindAnExactIdentifier() {
        DocsSearch.Result r = search.search("insufficient_quota", 5, DocsSearch.Mode.KEYWORD, true);
        assertThat(r.hits()).isNotEmpty();
        assertThat(r.hits().getFirst().chunk().text()).contains("insufficient_quota");
        assertThat(r.hits().getFirst().keywordRank()).isEqualTo(1);
        assertThat(r.vectorsUsed()).isFalse();
    }

    @Test
    void hybridMergesBothRankingsAndKeepsOneChunkPerSection() {
        DocsSearch.Result r = search.search("How does the circuit breaker skip a failing provider?", 8,
                DocsSearch.Mode.HYBRID, true);
        assertThat(r.vectorsUsed()).isTrue();
        assertThat(r.bestSimilarity()).isNotNull();
        assertThat(r.hits()).hasSize(8);
        assertThat(r.hits()).anyMatch(h -> h.keywordRank() != null && h.meaningRank() != null);
        List<String> sections = r.hits().stream().map(h -> h.chunk().path() + "#" + h.chunk().anchor()).toList();
        assertThat(sections).doesNotHaveDuplicates();
        for (int i = 1; i < r.hits().size(); i++) {
            assertThat(r.hits().get(i).score()).isLessThanOrEqualTo(r.hits().get(i - 1).score());
        }
    }

    @Test
    void onlyStopWordsFindNothingByKeyword() {
        assertThat(search.search("the and of is", 5, DocsSearch.Mode.KEYWORD, true).hits()).isEmpty();
    }

    @Test
    void anUnreadyOrBusyEmbedderFallsBackToKeywords() {
        EmbeddingProvider failing = new HashingEmbeddingProvider() {
            @Override
            public float[] embed(String text) {
                throw new IllegalStateException("queue full");
            }
        };
        VectorIndex vectors = new VectorIndex(corpus.size());
        vectors.set(0, new HashingEmbeddingProvider().embed(corpus.get(0).embeddingText()));
        DocsSearch busy = new DocsSearch(corpus, new LexicalIndex(corpus.chunks()), vectors, failing);
        DocsSearch.Result r = busy.search("token bucket rate limiting", 5, DocsSearch.Mode.HYBRID, true);
        assertThat(r.vectorsUsed()).isFalse();
        assertThat(r.onTopic()).isTrue();
        assertThat(r.hits()).isNotEmpty();

        DocsSearch empty = new DocsSearch(corpus, new LexicalIndex(corpus.chunks()), new VectorIndex(corpus.size()),
                new HashingEmbeddingProvider());
        assertThat(empty.search("token bucket", 5, DocsSearch.Mode.MEANING, true).hits()).isEmpty();
    }

    @Test
    void onlyTheCalibratedModelJudgesWhetherAQuestionIsOnTopic() {
        // Hashing vectors have their own similarity scale, so the MiniLM threshold does not apply.
        DocsSearch.Result r = search.search("best pizza topping", 5, DocsSearch.Mode.HYBRID, true);
        assertThat(r.onTopic()).isTrue();

        EmbeddingProvider minilmNamed = new HashingEmbeddingProvider() {
            @Override
            public String name() {
                return DocsSearch.CALIBRATED_MODEL;
            }
        };
        DocsSearch calibrated = DocsSearch.embedAll(corpus, minilmNamed);
        DocsSearch.Result far = calibrated.search("zebra quokka marmalade", 5, DocsSearch.Mode.HYBRID, true);
        assertThat(far.bestSimilarity()).isLessThan(DocsSearch.MIN_SIMILARITY);
        assertThat(far.onTopic()).isFalse();
    }

    @Test
    void aHalfBuiltIndexDoesNotCallAQuestionOffTopic() {
        EmbeddingProvider minilmNamed = new HashingEmbeddingProvider() {
            @Override
            public String name() {
                return DocsSearch.CALIBRATED_MODEL;
            }
        };
        VectorIndex vectors = new VectorIndex(corpus.size());
        vectors.set(0, minilmNamed.embed(corpus.get(0).embeddingText()));
        DocsSearch partial = new DocsSearch(corpus, new LexicalIndex(corpus.chunks()), vectors, minilmNamed);
        assertThat(partial.search("zebra quokka marmalade", 5, DocsSearch.Mode.HYBRID, true).onTopic()).isTrue();
        // Indexing ended and some chunks could not be embedded: judge with what there is.
        vectors.finish();
        assertThat(partial.search("zebra quokka marmalade", 5, DocsSearch.Mode.HYBRID, true).onTopic()).isFalse();
    }
}
