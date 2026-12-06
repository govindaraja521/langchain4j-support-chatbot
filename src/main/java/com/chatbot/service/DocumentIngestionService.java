package com.chatbot.service;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Ingests help-center articles into the in-memory vector store.
 *
 * Flow:
 *   raw text → split into chunks → embed each chunk → store in EmbeddingStore
 *
 * In production swap InMemoryEmbeddingStore for Chroma/Qdrant/pgvector.
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private final EmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingModel embeddingModel;

    public DocumentIngestionService(EmbeddingStore<TextSegment> embeddingStore,
                                    EmbeddingModel embeddingModel) {
        this.embeddingStore = embeddingStore;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Ingest a plain-text article.
     *
     * @param title   Article title (stored as metadata).
     * @param url     Source URL   (stored as metadata).
     * @param content Full text of the article.
     */
    public void ingest(String title, String url, String content) {
        log.info("Ingesting article: '{}'", title);

        Document document = Document.from(content, Metadata.from("title", title).put("url", url));

        // Split into overlapping chunks (500 tokens, 50-token overlap)
        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);
        List<TextSegment> segments = splitter.split(document);

        // Embed and store
        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);

        log.info("Ingested {} chunks from article '{}'", segments.size(), title);
    }
}
