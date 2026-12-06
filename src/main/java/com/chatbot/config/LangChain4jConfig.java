package com.chatbot.config;

import com.chatbot.service.RetrievalService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.util.List;

/**
 * Wires up LangChain4j components.
 *
 * ContentRetriever now delegates to RetrievalService.hybridSearch() so the LLM
 * receives the same chunks that passed the hybrid (vector + BM25 + RRF) ranking,
 * not a separate vector-only lookup.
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
     * Hybrid ContentRetriever — calls RetrievalService so both vector and BM25
     * results are fused before the LLM sees them.
     *
     * @Lazy breaks the circular dependency:
     *   RetrievalService → DocumentIngestionService → EmbeddingStore (bean)
     *   LangChain4jConfig → RetrievalService
     */
    @Bean
    public ContentRetriever contentRetriever(@Lazy RetrievalService retrievalService) {
        return query -> {
            String question = query.text();
            List<TextSegment> segments = retrievalService.hybridSearchAsSegments(question);
            return segments.stream()
                    .map(Content::from)
                    .toList();
        };
    }

    public MessageWindowChatMemory newMemory() {
        return MessageWindowChatMemory.withMaxMessages(props.getMaxMessages());
    }
}
