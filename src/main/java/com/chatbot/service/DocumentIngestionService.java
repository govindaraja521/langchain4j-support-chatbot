package com.chatbot.service;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ingests documents into the vector store and supports clearing the store.
 *
 * Flow:  raw text → split into chunks → embed → store
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private EmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingModel embeddingModel;
    private final AtomicInteger articleCount = new AtomicInteger(0);

    public DocumentIngestionService(EmbeddingStore<TextSegment> embeddingStore,
                                    EmbeddingModel embeddingModel) {
        this.embeddingStore = embeddingStore;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Ingest a plain-text article — split, embed and store.
     */
    public void ingest(String title, String url, String content) {
        log.info("Ingesting article: '{}'", title);

        Document document = Document.from(content, Metadata.from("title", title).put("url", url));

        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);
        List<TextSegment> segments = splitter.split(document);

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);
        articleCount.incrementAndGet();

        log.info("Ingested {} chunks from '{}'", segments.size(), title);
    }

    /**
     * Wipe the entire knowledge base by replacing the in-memory store with a fresh one.
     * All previously ingested documents are gone — ready for a clean set of articles.
     */
    public void clearAll() {
        log.info("Clearing knowledge base — replacing embedding store with empty store");
        this.embeddingStore = new InMemoryEmbeddingStore<>();
        this.articleCount.set(0);
    }

    /**
     * Expose the current store so the ContentRetriever always uses the latest reference.
     */
    public EmbeddingStore<TextSegment> getEmbeddingStore() {
        return embeddingStore;
    }

    public int getArticleCount() {
        return articleCount.get();
    }
}
