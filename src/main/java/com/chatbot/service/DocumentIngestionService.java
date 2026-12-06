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
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ingests documents into the vector store.
 *
 * The store is persisted to a JSON file on disk so ingested documents
 * survive application restarts. On startup the store is loaded from that
 * file; on shutdown (and after every ingest) it is saved back.
 *
 * Flow:  raw text → split into chunks → embed → store → save to disk
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private InMemoryEmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingModel embeddingModel;
    private final AtomicInteger articleCount = new AtomicInteger(0);
    private final Path storePath;

    public DocumentIngestionService(
            EmbeddingStore<TextSegment> embeddingStore,
            EmbeddingModel embeddingModel,
            @Value("${chatbot.store-path:./data/embedding-store.json}") String storePathStr) {

        this.embeddingModel = embeddingModel;
        this.storePath = Paths.get(storePathStr).toAbsolutePath();

        // Load persisted store from disk if it exists, otherwise use fresh store
        if (Files.exists(this.storePath)) {
            try {
                String json = Files.readString(this.storePath);
                this.embeddingStore = InMemoryEmbeddingStore.fromJson(json);
                log.info("Loaded embedding store from disk: {}", this.storePath);
            } catch (Exception e) {
                log.warn("Could not load embedding store from disk — starting fresh. Reason: {}", e.getMessage());
                this.embeddingStore = new InMemoryEmbeddingStore<>();
            }
        } else {
            this.embeddingStore = (InMemoryEmbeddingStore<TextSegment>) embeddingStore;
            log.info("No persisted store found — starting with empty store");
        }
    }

    /**
     * Ingest a plain-text article — split, embed, store, and persist to disk.
     */
    public void ingest(String title, String url, String content) {
        log.info("Ingesting article: '{}'", title);

        Document document = Document.from(content, dev.langchain4j.data.document.Metadata.from("title", title).put("url", url));

        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);
        List<TextSegment> segments = splitter.split(document);

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);
        articleCount.incrementAndGet();

        log.info("Ingested {} chunks from '{}'", segments.size(), title);
        saveToDisk();
    }

    /**
     * Ingest a PDF with page-count metadata stored on every chunk.
     * Estimates page number per chunk based on character position in the full text.
     */
    public void ingestWithPageMetadata(String title, String url, String content, int totalPages) {
        log.info("Ingesting PDF '{}' with {} pages", title, totalPages);

        int contentLength = content.length();
        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);

        // Split the whole document first
        Document document = Document.from(content,
                dev.langchain4j.data.document.Metadata.from("title", title).put("url", url).put("totalPages", String.valueOf(totalPages)));
        List<TextSegment> segments = splitter.split(document);

        // Estimate page number for each chunk by character offset
        List<TextSegment> segmentsWithPage = new java.util.ArrayList<>();
        int charPos = 0;
        for (TextSegment seg : segments) {
            int estimatedPage = Math.max(1,
                    (int) Math.ceil(((double) charPos / contentLength) * totalPages));
            dev.langchain4j.data.document.Metadata meta =
                    dev.langchain4j.data.document.Metadata.from("title", title)
                            .put("url", url)
                            .put("page", String.valueOf(estimatedPage))
                            .put("totalPages", String.valueOf(totalPages));
            segmentsWithPage.add(TextSegment.from(seg.text(), meta));
            charPos += seg.text().length();
        }

        List<Embedding> embeddings = embeddingModel.embedAll(segmentsWithPage).content();
        embeddingStore.addAll(embeddings, segmentsWithPage);
        articleCount.incrementAndGet();

        log.info("Ingested {} chunks from PDF '{}' ({} pages)", segmentsWithPage.size(), title, totalPages);
        saveToDisk();
    }

    /**
     * Wipe the entire knowledge base and persist the empty state to disk.
     */
    public void clearAll() {
        log.info("Clearing knowledge base");
        this.embeddingStore = new InMemoryEmbeddingStore<>();
        this.articleCount.set(0);
        saveToDisk();
    }

    /**
     * Save the current store to disk as JSON.
     * Called after every ingest and clear so the state is always up to date.
     */
    private void saveToDisk() {
        try {
            Files.createDirectories(storePath.getParent());
            Files.writeString(storePath, embeddingStore.serializeToJson());
            log.debug("Embedding store saved to {}", storePath);
        } catch (IOException e) {
            log.error("Failed to save embedding store to disk: {}", e.getMessage());
        }
    }

    /** Also save on clean shutdown. */
    @PreDestroy
    public void onShutdown() {
        log.info("Saving embedding store before shutdown");
        saveToDisk();
    }

    public EmbeddingStore<TextSegment> getEmbeddingStore() {
        return embeddingStore;
    }

    public int getArticleCount() {
        return articleCount.get();
    }
}
