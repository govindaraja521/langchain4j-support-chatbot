package com.chatbot.controller;

import com.chatbot.service.DocumentIngestionService;
import org.apache.tika.Tika;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Map;

/**
 * REST endpoints for ingesting help-center articles into the vector store.
 *
 * POST /api/documents/ingest  –  add an article by title, URL and plain text content.
 * POST /api/documents/upload  –  upload a PDF (or any Tika-supported file), extract text, and ingest.
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentIngestionService ingestionService;
    private final Tika tika = new Tika();

    public DocumentController(DocumentIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    /**
     * Ingest a plain-text article.
     */
    @PostMapping("/ingest")
    public ResponseEntity<Map<String, String>> ingest(@RequestBody Map<String, String> body) {
        String title   = body.getOrDefault("title", "Untitled");
        String url     = body.getOrDefault("url", "");
        String content = body.getOrDefault("content", "");

        if (content.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "content must not be empty"));
        }

        ingestionService.ingest(title, url, content);
        return ResponseEntity.ok(Map.of("status", "ingested", "title", title));
    }

    /**
     * Upload a PDF or any Tika-supported document, extract its text, and ingest it.
     *
     * Form fields:
     *   file  – the uploaded file (required)
     *   title – article title (optional, defaults to the filename)
     *   url   – source URL   (optional)
     */
    @PostMapping("/upload")
    public ResponseEntity<Map<String, String>> upload(
            @RequestParam("file")  MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "url",   required = false, defaultValue = "") String url) {

        if (file.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Uploaded file is empty."));
        }

        // Use filename as title if not provided
        if (title == null || title.isBlank()) {
            title = file.getOriginalFilename();
            if (title != null && title.contains(".")) {
                title = title.substring(0, title.lastIndexOf('.'));
            }
        }

        // Extract text using Apache Tika
        String extractedText;
        try (InputStream is = file.getInputStream()) {
            extractedText = tika.parseToString(is);
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Failed to extract text from file: " + e.getMessage()));
        }

        if (extractedText == null || extractedText.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "No text could be extracted from the uploaded file. Make sure it is a text-based PDF, not a scanned image."));
        }

        ingestionService.ingest(title, url, extractedText);
        return ResponseEntity.ok(Map.of(
                "status",    "ingested",
                "title",     title,
                "characters", String.valueOf(extractedText.length())
        ));
    }

    /**
     * Clear the entire knowledge base — wipes all ingested documents from the vector store.
     * DELETE /api/documents/clear
     */
    @DeleteMapping("/clear")
    public ResponseEntity<Map<String, String>> clear() {
        ingestionService.clearAll();
        return ResponseEntity.ok(Map.of("status", "cleared", "message", "All ingested documents removed."));
    }
}
