package com.chatbot.controller;

import com.chatbot.model.ChatRequest;
import com.chatbot.model.ChatResponse;
import com.chatbot.service.ChatService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST endpoint for the support chatbot.
 *
 * POST /api/chat  –  send a message, get a response (with guardrails applied).
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * Chat endpoint.
     *
     * Request body:
     * {
     *   "sessionId": "user-123",
     *   "message":   "How do I reset my password?"
     * }
     *
     * Response:
     * {
     *   "sessionId":       "user-123",
     *   "answer":          "To reset your password...",
     *   "blocked":         false,
     *   "handoffRequired": false,
     *   "reason":          null
     * }
     */
    @PostMapping("/chat")
    public ResponseEntity<ChatResponse> chat(@RequestBody ChatRequest request) {
        ChatResponse response = chatService.chat(request);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("Support Chatbot is running");
    }
}
