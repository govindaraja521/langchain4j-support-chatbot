package com.chatbot.service;

import com.chatbot.config.ChatbotProperties;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Hybrid retrieval: vector search + BM25, fused with Reciprocal Rank Fusion (RRF).
 *
 * Pipeline per query
 * ──────────────────
 * 1. Run vector search  → ranked list of (chunk, vectorScore)
 * 2. Run BM25 search    → ranked list of (chunk, bm25Score)
 * 3. Assign each chunk an RRF score:
 *       rrfScore = α / (k + vectorRank)  +  (1-α) / (k + bm25Rank)
 *    where α = chatbot.bm25-weight controls the blend (0 = pure vector, 1 = pure BM25).
 *    k = 60 is the standard RRF constant that dampens the effect of very top ranks.
 * 4. Sort by rrfScore descending, keep topK.
 * 5. bestScore() returns the highest raw vector score of the fused top results,
 *    used by ChatService to decide whether to call the LLM.
 */
@Service
public class RetrievalService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalService.class);

    /** Standard RRF smoothing constant — 60 is the value used in the original RRF paper. */
    private static final int RRF_K = 60;

    // ── result type ───────────────────────────────────────────────────────────

    /**
     * A single chunk returned by hybrid search with its fused score and
     * the original vector similarity for threshold gating.
     */
    public static class RetrievedChunk {
        private final String   text;
        private final Metadata metadata;
        private final double   rrfScore;      // fused rank score (higher is better)
        private final double   vectorScore;   // raw cosine similarity [0,1]

        RetrievedChunk(String text, Metadata metadata, double rrfScore, double vectorScore) {
            this.text        = text;
            this.metadata    = metadata;
            this.rrfScore    = rrfScore;
            this.vectorScore = vectorScore;
        }

        public String   getText()        { return text; }
        public Metadata getMetadata()    { return metadata; }
        public double   getRrfScore()    { return rrfScore; }
        public double   getVectorScore() { return vectorScore; }
    }

    // ── dependencies ─────────────────────────────────────────────────────────

    private final DocumentIngestionService ingestionService;
    private final EmbeddingModel           embeddingModel;
    private final BM25Index                bm25Index;
    private final ChatbotProperties        props;

    public RetrievalService(DocumentIngestionService ingestionService,
                            EmbeddingModel embeddingModel,
                            BM25Index bm25Index,
                            ChatbotProperties props) {
        this.ingestionService = ingestionService;
        this.embeddingModel   = embeddingModel;
        this.bm25Index        = bm25Index;
        this.props            = props;
    }

    // ── public API ────────────────────────────────────────────────────────────

    /**
     * Run hybrid search and return topK chunks ranked by RRF score.
     *
     * Never returns null; returns an empty list when the store is empty.
     */
    public List<RetrievedChunk> hybridSearch(String question) {
        int topK = props.getTopK();

        // ── 1. Vector search ─────────────────────────────────────────────────
        List<EmbeddingMatch<TextSegment>> vectorMatches = vectorSearch(question, topK * 2);

        // ── 2. BM25 search ───────────────────────────────────────────────────
        List<BM25Index.SearchResult> bm25Matches = bm25Index.search(question, topK * 2);

        if (vectorMatches.isEmpty() && bm25Matches.isEmpty()) {
            return List.of();
        }

        // ── 3. Build rank maps keyed by chunk text ────────────────────────────
        // Using the chunk text as the join key because BM25 and the vector store
        // each have their own IDs with no shared identifier.
        Map<String, Integer> vectorRank = new LinkedHashMap<>();
        Map<String, Double>  vectorScoreMap = new HashMap<>();
        for (int i = 0; i < vectorMatches.size(); i++) {
            String text = vectorMatches.get(i).embedded().text();
            vectorRank.put(text, i + 1);                              // 1-based rank
            vectorScoreMap.put(text, vectorMatches.get(i).score());
        }

        Map<String, Integer> bm25Rank = new LinkedHashMap<>();
        for (int i = 0; i < bm25Matches.size(); i++) {
            bm25Rank.put(bm25Matches.get(i).text, i + 1);
        }

        // ── 4. Union of all chunk texts ───────────────────────────────────────
        Set<String> allTexts = new LinkedHashSet<>();
        allTexts.addAll(vectorRank.keySet());
        allTexts.addAll(bm25Rank.keySet());

        // α controls BM25 weight; (1-α) is the vector weight.
        // bm25Weight=0 → pure vector, bm25Weight=1 → pure BM25
        double alpha = props.getBm25Weight();   // from chatbot.bm25-weight

        // ── 5. Build metadata lookup from vector matches ──────────────────────
        Map<String, Metadata> metadataMap = new HashMap<>();
        for (EmbeddingMatch<TextSegment> m : vectorMatches) {
            metadataMap.put(m.embedded().text(), m.embedded().metadata());
        }
        for (BM25Index.SearchResult r : bm25Matches) {
            metadataMap.putIfAbsent(r.text, r.metadata);
        }

        // ── 6. Compute RRF score for every chunk ──────────────────────────────
        // A chunk that only appears in one list still gets a contribution from
        // the other list at rank = (list size + 1), which penalises its absence.
        int vectorMissRank = vectorMatches.size() + 1;
        int bm25MissRank   = bm25Matches.size()   + 1;

        List<RetrievedChunk> fused = new ArrayList<>(allTexts.size());

        for (String text : allTexts) {
            int vRank = vectorRank.getOrDefault(text, vectorMissRank);
            int bRank = bm25Rank.getOrDefault(text, bm25MissRank);

            double vectorContrib = (1.0 - alpha) / (RRF_K + vRank);
            double bm25Contrib   = alpha          / (RRF_K + bRank);
            double rrfScore      = vectorContrib + bm25Contrib;

            double vScore = vectorScoreMap.getOrDefault(text, 0.0);
            Metadata meta = metadataMap.getOrDefault(text, Metadata.from("title", "unknown"));

            fused.add(new RetrievedChunk(text, meta, rrfScore, vScore));
        }

        // ── 7. Sort by RRF score and trim to topK ─────────────────────────────
        fused.sort(Comparator.comparingDouble(RetrievedChunk::getRrfScore).reversed());
        List<RetrievedChunk> results = fused.subList(0, Math.min(topK, fused.size()));

        log.debug("Hybrid search: vectorHits={} bm25Hits={} fused={} returned={}",
                vectorMatches.size(), bm25Matches.size(), fused.size(), results.size());

        return Collections.unmodifiableList(results);
    }

    /**
     * Highest raw vector-similarity score among the fused top results.
     * Used by ChatService to gate whether the LLM should be called.
     * Returns 0.0 when nothing was found.
     */
    public double bestScore(String question) {
        List<RetrievedChunk> chunks = hybridSearch(question);
        return chunks.stream()
                .mapToDouble(RetrievedChunk::getVectorScore)
                .max()
                .orElse(0.0);
    }

    /**
     * Returns true when at least one fused chunk has a vector score above the
     * configured minimum. BM25-only hits (vectorScore=0) never pass this gate —
     * they can boost rank but cannot unblock the LLM on their own.
     */
    public boolean hasRelevantContent(String question) {
        double best = bestScore(question);
        log.debug("Best vector score after hybrid search: {} (threshold: {})",
                String.format("%.3f", best), props.getMinScore());
        return best >= props.getMinScore();
    }

    // ── used by LangChain4jConfig ─────────────────────────────────────────────

    /**
     * Returns the same fused chunks as hybridSearch() but already converted to
     * LangChain4j TextSegments, ready for the ContentRetriever.
     */
    public List<TextSegment> hybridSearchAsSegments(String question) {
        return hybridSearch(question).stream()
                .map(c -> TextSegment.from(c.getText(), c.getMetadata()))
                .toList();
    }

    // ── private helpers ───────────────────────────────────────────────────────

    private List<EmbeddingMatch<TextSegment>> vectorSearch(String question, int maxResults) {
        if (!(ingestionService.getEmbeddingStore() instanceof InMemoryEmbeddingStore<TextSegment> store)) {
            log.warn("RetrievalService: store is not InMemoryEmbeddingStore — skipping vector search");
            return List.of();
        }

        Embedding queryEmbedding = embeddingModel.embed(question).content();

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(maxResults)
                .minScore(0.0)   // fetch all; threshold is applied after RRF
                .build();

        EmbeddingSearchResult<TextSegment> result = store.search(request);
        return result.matches();
    }
}
