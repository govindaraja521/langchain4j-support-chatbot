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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ingests documents into the vector store and the BM25 index.
 *
 * The vector store is persisted to a JSON file on disk so ingested documents
 * survive application restarts. On startup the store is loaded from that
 * file; on shutdown (and after every ingest) it is saved back.
 *
 * Flow:  raw text → split into chunks → embed → store (vector + BM25) → save to disk
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private InMemoryEmbeddingStore<TextSegment> embeddingStore;
    private final EmbeddingModel embeddingModel;
    private final BM25Index      bm25Index;
    private final AtomicInteger  articleCount = new AtomicInteger(0);
    private final Path           storePath;

    public DocumentIngestionService(
            EmbeddingStore<TextSegment> embeddingStore,
            EmbeddingModel embeddingModel,
            BM25Index bm25Index,
            @Value("${chatbot.store-path:./data/embedding-store.json}") String storePathStr) {

        this.embeddingModel = embeddingModel;
        this.bm25Index      = bm25Index;
        this.storePath      = Paths.get(storePathStr).toAbsolutePath();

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
     * Ingest a plain-text article — split, embed, store in vector+BM25, and persist to disk.
     *
     * Fix: metadata is built fresh for every chunk so the url is always
     * exactly the one passed in — never inherited from a previous ingest session.
     */
    public void ingest(String title, String url, String content) {
        log.info("Ingesting article: '{}'", title);

        // Split the raw document (no metadata on the Document itself — we set
        // it explicitly on each TextSegment below to avoid bleed-over).
        Document document = Document.from(content);
        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);
        List<TextSegment> rawSegments = splitter.split(document);

        // Build segments with clean, per-chunk metadata
        List<TextSegment> segments = new ArrayList<>(rawSegments.size());
        for (TextSegment seg : rawSegments) {
            Metadata meta = Metadata.from("title", title).put("url", url);
            segments.add(TextSegment.from(seg.text(), meta));
        }

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);

        // Index each chunk in BM25 with its own UUID so it is independently retrievable
        for (TextSegment seg : segments) {
            String chunkId = UUID.randomUUID().toString();
            bm25Index.index(chunkId, seg.text(), seg.metadata());
        }

        articleCount.incrementAndGet();
        log.info("Ingested {} chunks from '{}'", segments.size(), title);
        saveToDisk();
    }

    /**
     * Ingest a PDF with page-count metadata stored on every chunk.
     * Estimates page number per chunk based on character position in the full text.
     *
     * Fix: same as ingest() — metadata is constructed fresh per segment.
     */
    public void ingestWithPageMetadata(String title, String url, String content, int totalPages) {
        log.info("Ingesting PDF '{}' with {} pages", title, totalPages);

        int contentLength = content.length();
        DocumentSplitter splitter = DocumentSplitters.recursive(500, 50);

        Document document = Document.from(content);
        List<TextSegment> rawSegments = splitter.split(document);

        // Build segments with clean, per-chunk metadata including estimated page
        List<TextSegment> segments = new ArrayList<>(rawSegments.size());
        int charPos = 0;
        for (TextSegment seg : rawSegments) {
            int estimatedPage = Math.max(1,
                    (int) Math.ceil(((double) charPos / contentLength) * totalPages));
            Metadata meta = Metadata.from("title", title)
                    .put("url", url)
                    .put("page", String.valueOf(estimatedPage))
                    .put("totalPages", String.valueOf(totalPages));
            segments.add(TextSegment.from(seg.text(), meta));
            charPos += seg.text().length();
        }

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);

        // Index each chunk in BM25
        for (TextSegment seg : segments) {
            String chunkId = UUID.randomUUID().toString();
            bm25Index.index(chunkId, seg.text(), seg.metadata());
        }

        articleCount.incrementAndGet();
        log.info("Ingested {} chunks from PDF '{}' ({} pages)", segments.size(), title, totalPages);
        saveToDisk();
    }

    /**
     * Wipe the entire knowledge base (vector store + BM25 index) and persist the empty state to disk.
     */
    public void clearAll() {
        log.info("Clearing knowledge base");
        this.embeddingStore = new InMemoryEmbeddingStore<>();
        this.bm25Index.clear();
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
