package com.chatbot.controller;

import com.chatbot.service.DocumentIngestionService;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.ToXMLContentHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.ContentHandler;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * REST endpoints for ingesting documents into the vector store.
 *
 * POST   /api/documents/ingest      – plain text content
 * POST   /api/documents/upload      – PDF / DOC / TXT file upload (Tika extraction)
 * POST   /api/documents/ingest-url  – fetch a public URL and ingest its content
 * DELETE /api/documents/clear       – wipe all ingested documents
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private static final Logger log = LoggerFactory.getLogger(DocumentController.class);

    private final DocumentIngestionService ingestionService;
    private final Tika tika = new Tika();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DocumentController(DocumentIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    /**
     * Ingest plain-text content directly.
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
        return ResponseEntity.ok(Map.of(
                "status",     "ingested",
                "title",      title,
                "characters", String.valueOf(content.length())
        ));
    }

    /**
     * Upload a file (PDF, DOC, DOCX, TXT), extract text with page metadata via Tika, and ingest.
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

        if (title == null || title.isBlank()) {
            title = file.getOriginalFilename();
            if (title != null && title.contains(".")) {
                title = title.substring(0, title.lastIndexOf('.'));
            }
        }

        // Extract text with page-aware metadata using Tika
        String extractedText;
        int pageCount = 1;
        try (InputStream is = file.getInputStream()) {
            Metadata metadata = new Metadata();
            metadata.set(Metadata.CONTENT_TYPE, "application/pdf");
            extractedText = tika.parseToString(is, metadata);

            // Try to get page count from metadata
            String pages = metadata.get("xmpTPg:NPages");
            if (pages == null) pages = metadata.get("meta:page-count");
            if (pages != null) {
                try { pageCount = Integer.parseInt(pages); } catch (NumberFormatException ignored) {}
            }
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Failed to extract text: " + e.getMessage()));
        }

        if (extractedText == null || extractedText.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "No text extracted. Make sure it is a digital PDF, not a scanned image."));
        }

        ingestionService.ingestWithPageMetadata(title, url, extractedText, pageCount);

        return ResponseEntity.ok(Map.of(
                "status",     "ingested",
                "title",      title,
                "characters", String.valueOf(extractedText.length()),
                "pages",      String.valueOf(pageCount)
        ));
    }

    /**
     * Fetch a public URL, extract its text content via Tika, and ingest it.
     */
    @PostMapping("/ingest-url")
    public ResponseEntity<Map<String, String>> ingestUrl(@RequestBody Map<String, String> body) {
        String url   = body.getOrDefault("url", "").trim();
        String title = body.getOrDefault("title", "").trim();

        if (url.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "url must not be empty"));
        }

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://" + url;
        }

        if (title.isBlank()) title = url;

        log.info("Fetching URL for ingestion: {}", url);

        String rawHtml;
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "Mozilla/5.0 (compatible; AurumAI/1.0)")
                    .GET()
                    .build();

            HttpResponse<InputStream> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", "URL returned HTTP " + response.statusCode()));
            }

            try (InputStream bodyStream = response.body()) {
                rawHtml = tika.parseToString(bodyStream);
            }
        } catch (Exception e) {
            log.error("Failed to fetch URL: {}", url, e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Failed to fetch URL: " + e.getMessage()));
        }

        if (rawHtml == null || rawHtml.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "No text could be extracted from the URL."));
        }

        String cleanText = rawHtml.replaceAll("\\s{3,}", "\n\n").trim();
        ingestionService.ingest(title, url, cleanText);

        log.info("Ingested URL '{}' — {} characters", url, cleanText.length());
        return ResponseEntity.ok(Map.of(
                "status",     "ingested",
                "title",      title,
                "url",        url,
                "characters", String.valueOf(cleanText.length())
        ));
    }

    /**
     * Clear the entire knowledge base.
     */
    @DeleteMapping("/clear")
    public ResponseEntity<Map<String, String>> clear() {
        ingestionService.clearAll();
        return ResponseEntity.ok(Map.of("status", "cleared", "message", "All ingested documents removed."));
    }
}
