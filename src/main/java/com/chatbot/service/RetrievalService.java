package com.chatbot.service;

import com.chatbot.config.ChatbotProperties;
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

import java.util.List;

/**
 * Pre-LLM retrieval check.
 *
 * Before calling the LLM, this service searches the vector store and returns
 * the best matching score. If the score is below the threshold, the LLM is
 * never called — saving cost and returning an instant "I don't know".
 */
@Service
public class RetrievalService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalService.class);

    private final DocumentIngestionService ingestionService;
    private final EmbeddingModel embeddingModel;
    private final ChatbotProperties props;

    public RetrievalService(DocumentIngestionService ingestionService,
                            EmbeddingModel embeddingModel,
                            ChatbotProperties props) {
        this.ingestionService = ingestionService;
        this.embeddingModel   = embeddingModel;
        this.props            = props;
    }

    /**
     * Returns the top matching chunks with their scores.
     * Used by ChatService to decide whether to call the LLM at all.
     */
    public List<EmbeddingMatch<TextSegment>> search(String question) {
        Embedding queryEmbedding = embeddingModel.embed(question).content();

        if (!(ingestionService.getEmbeddingStore() instanceof InMemoryEmbeddingStore<TextSegment> store)) {
            log.warn("RetrievalService: store is not InMemoryEmbeddingStore — skipping pre-check");
            return List.of();
        }

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(props.getTopK())
                .minScore(0.0) // fetch all scores so we can inspect the best one
                .build();

        EmbeddingSearchResult<TextSegment> result = store.search(request);
        return result.matches();
    }

    /**
     * Returns the highest similarity score for the question against the vector store.
     * Returns 0.0 if the store is empty or no matches found.
     */
    public double bestScore(String question) {
        List<EmbeddingMatch<TextSegment>> matches = search(question);
        return matches.stream()
                .mapToDouble(EmbeddingMatch::score)
                .max()
                .orElse(0.0);
    }

    /**
     * Returns true if there is at least one chunk that meets the minimum score threshold.
     * If false, the LLM should NOT be called.
     */
    public boolean hasRelevantContent(String question) {
        double best = bestScore(question);
        log.debug("Best retrieval score for question: {:.3f} (threshold: {})", best, props.getMinScore());
        return best >= props.getMinScore();
    }
}
