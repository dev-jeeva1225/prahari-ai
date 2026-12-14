package ai.prahari.ask;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.QueryBuilder;

/**
 * BM25 keyword search over the chunks, held in memory. English stemming and stop words come
 * from Lucene's {@link EnglishAnalyzer}. The section path (title and headings) is its own field,
 * so a heading word scores against other headings, not against long bodies. Boosting that field
 * did not help on the dev set, and neither did adding question words ("how", "what") to the
 * stop words: keyword-only ranking improved slightly, but the fused ranking got worse.
 *
 * <p>Lucene rather than PostgreSQL full-text search: {@code ts_rank} has no inverse document
 * frequency, so a word found in every page ("Prahari", "gateway") counts as much as a rare one.
 * BM25 weighs rare words up, and for about 650 chunks the whole index is a few megabytes.
 */
final class LexicalIndex {

    private static final String ORDINAL = "ordinal";
    private static final String SECTION = "section";
    private static final String BODY = "body";

    private final Analyzer analyzer = new EnglishAnalyzer();
    private final IndexSearcher searcher;

    LexicalIndex(List<DocChunk> chunks) {
        ByteBuffersDirectory directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            for (int i = 0; i < chunks.size(); i++) {
                DocChunk chunk = chunks.get(i);
                Document doc = new Document();
                doc.add(new StoredField(ORDINAL, i));
                doc.add(new TextField(SECTION, chunk.section(), Field.Store.NO));
                doc.add(new TextField(BODY, Markdown.plain(chunk.text()), Field.Store.NO));
                writer.addDocument(doc);
            }
            writer.commit();
            searcher = new IndexSearcher(DirectoryReader.open(directory));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Best matches first. Empty when the question has no searchable words (only stop words). */
    List<Ranked> search(String question, int limit) {
        QueryBuilder builder = new QueryBuilder(analyzer);
        Query section = builder.createBooleanQuery(SECTION, question);
        Query body = builder.createBooleanQuery(BODY, question);
        if (section == null && body == null) {
            return List.of();
        }
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        if (section != null) {
            query.add(section, BooleanClause.Occur.SHOULD);
        }
        if (body != null) {
            query.add(body, BooleanClause.Occur.SHOULD);
        }
        try {
            TopDocs top = searcher.search(query.build(), limit);
            List<Ranked> out = new ArrayList<>(top.scoreDocs.length);
            for (ScoreDoc hit : top.scoreDocs) {
                int ordinal = searcher.storedFields().document(hit.doc).getField(ORDINAL).numericValue().intValue();
                out.add(new Ranked(ordinal, hit.score));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
