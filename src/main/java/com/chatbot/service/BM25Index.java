package com.chatbot.service;

import dev.langchain4j.data.document.Metadata;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * In-memory BM25 index for keyword search.
 *
 * BM25 formula:
 *   score(D, Q) = Σ IDF(qi) * (tf(qi,D) * (k1+1)) / (tf(qi,D) + k1*(1 - b + b*(|D|/avgdl)))
 *
 * where:
 *   k1  = 1.5  (term frequency saturation)
 *   b   = 0.75 (length normalisation)
 *   IDF = log((N - df + 0.5) / (df + 0.5) + 1)
 */
@Component
public class BM25Index {

    private static final double K1 = 1.5;
    private static final double B  = 0.75;

    // ── internal document record ──────────────────────────────────────────────

    private static class DocEntry {
        final String   docId;
        final String   text;
        final Metadata metadata;
        final Map<String, Integer> termFreq;   // term → raw count in this doc
        final int      length;                 // token count

        DocEntry(String docId, String text, Metadata metadata,
                 Map<String, Integer> termFreq, int length) {
            this.docId    = docId;
            this.text     = text;
            this.metadata = metadata;
            this.termFreq = termFreq;
            this.length   = length;
        }
    }

    // ── result record (public) ────────────────────────────────────────────────

    public static class SearchResult {
        public final String   docId;
        public final double   score;
        public final String   text;
        public final Metadata metadata;

        SearchResult(String docId, double score, String text, Metadata metadata) {
            this.docId    = docId;
            this.score    = score;
            this.text     = text;
            this.metadata = metadata;
        }
    }

    // ── state ─────────────────────────────────────────────────────────────────

    private final List<DocEntry>         docs      = new ArrayList<>();
    private final Map<String, Integer>   docFreq   = new HashMap<>();  // term → # docs containing it
    private long totalTokens = 0;

    // ── public API ────────────────────────────────────────────────────────────

    /**
     * Index a chunk. Safe to call from multiple threads (synchronized).
     */
    public synchronized void index(String docId, String text, Metadata metadata) {
        Map<String, Integer> tf = termFrequencies(tokenize(text));
        int length = tf.values().stream().mapToInt(Integer::intValue).sum();

        DocEntry entry = new DocEntry(docId, text, metadata, tf, length);
        docs.add(entry);
        totalTokens += length;

        // update document-frequency counts
        for (String term : tf.keySet()) {
            docFreq.merge(term, 1, Integer::sum);
        }
    }

    /**
     * BM25 search. Returns up to topK results sorted by descending score.
     */
    public synchronized List<SearchResult> search(String query, int topK) {
        if (docs.isEmpty()) {
            return List.of();
        }

        List<String> queryTerms = tokenize(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        double avgdl = (double) totalTokens / docs.size();
        int    n     = docs.size();

        List<SearchResult> results = new ArrayList<>(docs.size());

        for (DocEntry doc : docs) {
            double score = 0.0;
            for (String term : queryTerms) {
                int df  = docFreq.getOrDefault(term, 0);
                int tf  = doc.termFreq.getOrDefault(term, 0);
                if (tf == 0) continue;

                double idf = Math.log((n - df + 0.5) / (df + 0.5) + 1.0);
                double numerator   = tf * (K1 + 1.0);
                double denominator = tf + K1 * (1.0 - B + B * (doc.length / avgdl));
                score += idf * (numerator / denominator);
            }
            if (score > 0.0) {
                results.add(new SearchResult(doc.docId, score, doc.text, doc.metadata));
            }
        }

        results.sort(Comparator.comparingDouble((SearchResult r) -> r.score).reversed());
        return results.subList(0, Math.min(topK, results.size()));
    }

    /**
     * Remove all indexed documents.
     */
    public synchronized void clear() {
        docs.clear();
        docFreq.clear();
        totalTokens = 0;
    }

    public synchronized int size() {
        return docs.size();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Split on non-alphanumeric characters and lowercase. */
    static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        List<String> tokens = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    private static Map<String, Integer> termFrequencies(List<String> tokens) {
        Map<String, Integer> tf = new HashMap<>();
        for (String token : tokens) {
            tf.merge(token, 1, Integer::sum);
        }
        return tf;
    }
}
