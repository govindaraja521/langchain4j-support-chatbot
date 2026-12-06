package com.chatbot.controller;

import com.chatbot.service.DocumentIngestionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * REST endpoint for ingesting help-center articles into the vector store.
 *
 * POST /api/documents/ingest  –  add an article by title, URL and content.
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentIngestionService ingestionService;

    public DocumentController(DocumentIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    /**
     * Ingest a help article.
     *
     * Request body:
     * {
     *   "title":   "How to Reset Your Password",
     *   "url":     "https://help.example.com/reset-password",
     *   "content": "To reset your password, go to Settings > Security..."
     * }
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
}
