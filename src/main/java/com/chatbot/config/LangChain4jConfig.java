package com.chatbot.config;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires up the LangChain4j components:
 *   - In-memory embedding store (swap for Chroma/Qdrant/pgvector in production)
 *   - Content retriever backed by the embedding store
 *   - Chat memory factory (one window per session)
 */
@Configuration
public class LangChain4jConfig {

    private final ChatbotProperties props;

    public LangChain4jConfig(ChatbotProperties props) {
        this.props = props;
    }

    /**
     * In-memory vector store – zero infrastructure needed for local dev.
     * Replace with:
     *   new ChromaEmbeddingStore(...)
     *   new QdrantEmbeddingStore(...)
     *   PgVectorEmbeddingStore.builder()...build()
     */
    @Bean
    public EmbeddingStore<TextSegment> embeddingStore() {
        return new InMemoryEmbeddingStore<>();
    }

    /**
     * Retriever that queries the embedding store with a similarity threshold
     * and returns the top-k most relevant chunks.
     */
    @Bean
    public ContentRetriever contentRetriever(EmbeddingStore<TextSegment> embeddingStore,
                                             EmbeddingModel embeddingModel) {
        return EmbeddingStoreContentRetriever.builder()
                .embeddingStore(embeddingStore)
                .embeddingModel(embeddingModel)
                .maxResults(props.getTopK())
                .minScore(props.getMinScore())
                .build();
    }

    /**
     * Factory method – call this to get a fresh MessageWindowChatMemory
     * keyed to a session ID.  Services use this directly.
     */
    public MessageWindowChatMemory newMemory() {
        return MessageWindowChatMemory.withMaxMessages(props.getMaxMessages());
    }
}
