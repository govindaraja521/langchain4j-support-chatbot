package com.chatbot.config;

import com.chatbot.service.DocumentIngestionService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * Wires up LangChain4j components.
 *
 * The ContentRetriever is built as a delegating wrapper so that when
 * DocumentIngestionService.clearAll() replaces the EmbeddingStore with a
 * fresh one, the retriever automatically queries the new store.
 */
@Configuration
public class LangChain4jConfig {

    private final ChatbotProperties props;

    public LangChain4jConfig(ChatbotProperties props) {
        this.props = props;
    }

    @Bean
    public EmbeddingStore<TextSegment> embeddingStore() {
        return new InMemoryEmbeddingStore<>();
    }

    /**
     * Delegating ContentRetriever — always reads the current store from
     * DocumentIngestionService, so clearing and replacing the store is reflected
     * immediately without restarting the app.
     */
    @Bean
    public ContentRetriever contentRetriever(@Lazy DocumentIngestionService ingestionService,
                                             EmbeddingModel embeddingModel) {
        return queryEmbedding -> {
            EmbeddingStoreContentRetriever delegate =
                    EmbeddingStoreContentRetriever.builder()
                            .embeddingStore(ingestionService.getEmbeddingStore())
                            .embeddingModel(embeddingModel)
                            .maxResults(props.getTopK())
                            .minScore(props.getMinScore())
                            .build();
            return delegate.retrieve(queryEmbedding);
        };
    }

    public MessageWindowChatMemory newMemory() {
        return MessageWindowChatMemory.withMaxMessages(props.getMaxMessages());
    }
}
