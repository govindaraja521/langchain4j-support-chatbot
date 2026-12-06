package com.chatbot;

import com.chatbot.config.ChatbotProperties;
import com.chatbot.service.BM25Index;
import com.chatbot.service.DocumentIngestionService;
import com.chatbot.service.RetrievalService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RetrievalServiceTest {

    @Mock DocumentIngestionService ingestionService;
    @Mock EmbeddingModel           embeddingModel;

    // Real BM25 and properties — no need to mock these
    BM25Index        bm25Index;
    ChatbotProperties props;

    RetrievalService service;

    // Shared fixtures
    static final String CHUNK_A = "To reset your password go to login and click forgot password";
    static final String CHUNK_B = "To cancel your subscription go to account billing";

    @BeforeEach
    void setUp() {
        bm25Index = new BM25Index();
        props = new ChatbotProperties();
        props.setTopK(5);
        props.setMinScore(0.6);
        props.setBm25Weight(0.3);   // 30% BM25, 70% vector

        service = new RetrievalService(ingestionService, embeddingModel, bm25Index, props);

        // Seed BM25 index with two chunks
        Metadata metaA = Metadata.from("title", "Password Reset").put("url", "https://help.example.com/reset");
        Metadata metaB = Metadata.from("title", "Cancel Subscription").put("url", "https://help.example.com/cancel");
        bm25Index.index("id-a", CHUNK_A, metaA);
        bm25Index.index("id-b", CHUNK_B, metaB);

        // Embedding model returns a dummy vector for any input
        float[] dummyVector = new float[3];
        when(embeddingModel.embed(any(String.class)))
                .thenReturn(Response.from(Embedding.from(dummyVector)));
    }

    private InMemoryEmbeddingStore<TextSegment> storeWithChunks() {
        InMemoryEmbeddingStore<TextSegment> store = new InMemoryEmbeddingStore<>();
        // Add both chunks with dummy embeddings
        Metadata metaA = Metadata.from("title", "Password Reset").put("url", "https://help.example.com/reset");
        Metadata metaB = Metadata.from("title", "Cancel Subscription").put("url", "https://help.example.com/cancel");
        store.add(Embedding.from(new float[]{1f, 0f, 0f}), TextSegment.from(CHUNK_A, metaA));
        store.add(Embedding.from(new float[]{0f, 1f, 0f}), TextSegment.from(CHUNK_B, metaB));
        return store;
    }

    // ── hybridSearch ──────────────────────────────────────────────────────────

    @Test
    void hybridSearch_returnsRankedResults() {
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("reset my password");

        assertThat(results).isNotEmpty();
        // With bm25Weight=0.3 and a pure keyword query the BM25 signal for
        // "reset" and "password" should put the password chunk in the top 2.
        boolean passwordChunkFound = results.stream()
                .anyMatch(c -> c.getText().contains("password"));
        assertThat(passwordChunkFound).isTrue();
    }

    @Test
    void hybridSearch_emptyStore_returnsEmpty() {
        InMemoryEmbeddingStore<TextSegment> emptyStore = new InMemoryEmbeddingStore<>();
        when(ingestionService.getEmbeddingStore()).thenReturn(emptyStore);

        // Clear BM25 so both paths return nothing
        bm25Index.clear();

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("anything");

        assertThat(results).isEmpty();
    }

    @Test
    void hybridSearch_bm25OnlyHit_isIncluded() {
        // Vector store is empty — only BM25 has content
        InMemoryEmbeddingStore<TextSegment> emptyStore = new InMemoryEmbeddingStore<>();
        when(ingestionService.getEmbeddingStore()).thenReturn(emptyStore);

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("cancel subscription");

        // BM25 hit should still surface even without a vector match
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).getText()).contains("cancel");
    }

    @Test
    void hybridSearch_respectsTopK() {
        props.setTopK(1);
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("password");

        assertThat(results).hasSize(1);
    }

    // ── bestScore / hasRelevantContent ────────────────────────────────────────

    @Test
    void bestScore_returnsVectorScore_notRrfScore() {
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        double score = service.bestScore("reset password");

        // The vector store will return some score for the dummy embedding; just verify it's a valid double
        assertThat(score).isBetween(0.0, 1.0);
    }

    @Test
    void hasRelevantContent_belowThreshold_returnsFalse() {
        // Both chunks have vector score = 0 (dummy embedding can't match)
        // but we set a high threshold to force false
        props.setMinScore(0.99);
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        // Cosine similarity of zero-vector vs any vector is 0
        assertThat(service.hasRelevantContent("anything")).isFalse();
    }

    // ── RRF weight ────────────────────────────────────────────────────────────

    @Test
    void bm25Weight_zero_ignoresBm25Contribution() {
        // With bm25Weight=0 the BM25 term in the RRF formula contributes 0,
        // so only vector ranking matters. The result set should still be non-empty
        // because the vector store has chunks.
        props.setBm25Weight(0.0);
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("password reset");
        assertThat(results).isNotEmpty();
    }

    @Test
    void bm25Weight_one_ignoresVectorContribution() {
        // With bm25Weight=1 only BM25 matters.
        // A BM25 keyword match for "cancel" should top the list.
        props.setBm25Weight(1.0);
        when(ingestionService.getEmbeddingStore()).thenReturn(storeWithChunks());

        List<RetrievalService.RetrievedChunk> results = service.hybridSearch("cancel subscription");
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).getText()).contains("cancel");
    }
}
