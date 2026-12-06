package com.chatbot.service;

import com.chatbot.guardrails.GuardrailResult;
import com.chatbot.guardrails.InputGuardrail;
import com.chatbot.guardrails.OutputGuardrail;
import com.chatbot.model.ChatRequest;
import com.chatbot.model.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestrates the full chat pipeline:
 *
 *   User message
 *       ↓
 *   InputGuardrail      (off-topic / injection / PII check)
 *       ↓
 *   RetrievalService    (pre-LLM score check — skips LLM if no relevant content)
 *       ↓
 *   SupportAssistant    (RAG retrieval + LLM — only called when score ≥ threshold)
 *       ↓
 *   OutputGuardrail     (PII leakage / low-confidence / competitor check)
 *       ↓
 *   ChatResponse        (answer + confidence score | blocked | noContent | handoff)
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final SupportAssistant  assistant;
    private final InputGuardrail    inputGuardrail;
    private final OutputGuardrail   outputGuardrail;
    private final RetrievalService  retrievalService;

    public ChatService(SupportAssistant assistant,
                       InputGuardrail inputGuardrail,
                       OutputGuardrail outputGuardrail,
                       RetrievalService retrievalService) {
        this.assistant        = assistant;
        this.inputGuardrail   = inputGuardrail;
        this.outputGuardrail  = outputGuardrail;
        this.retrievalService = retrievalService;
    }

    public ChatResponse chat(ChatRequest request) {
        String sessionId   = request.getSessionId();
        String userMessage = request.getMessage();

        log.debug("Chat request – session={} message='{}'", sessionId, userMessage);

        // ── 1. Input guardrail ────────────────────────────────────────────
        GuardrailResult inputResult = inputGuardrail.check(userMessage);
        if (inputResult.isBlocked()) {
            log.info("Input blocked – session={} reason='{}'", sessionId, inputResult.getMessage());
            return ChatResponse.blocked(sessionId, inputResult.getMessage());
        }

        // ── 2. Pre-LLM retrieval score check ──────────────────────────────
        // Search the vector store BEFORE calling the LLM.
        // If nothing scores above the threshold, return immediately — no LLM cost.
        double bestScore = retrievalService.bestScore(userMessage);
        log.debug("Best retrieval score={} for session={}", String.format("%.3f", bestScore), sessionId);

        if (!retrievalService.hasRelevantContent(userMessage)) {
            log.info("No relevant content found (best score={}) – skipping LLM – session={}",
                    String.format("%.3f", bestScore), sessionId);
            return ChatResponse.noContent(sessionId);
        }

        // ── 3. LLM + RAG ──────────────────────────────────────────────────
        String llmAnswer;
        try {
            llmAnswer = assistant.chat(sessionId, userMessage);
        } catch (Exception e) {
            log.error("LLM call failed – session={}", sessionId, e);
            return ChatResponse.blocked(sessionId, "Service temporarily unavailable. Please try again.");
        }

        // ── 4. Output guardrail ───────────────────────────────────────────
        GuardrailResult outputResult = outputGuardrail.check(llmAnswer);

        if (outputResult.isBlocked()) {
            log.warn("Output blocked – session={} reason='{}'", sessionId, outputResult.getMessage());
            return ChatResponse.blocked(sessionId, outputResult.getMessage());
        }

        if (outputResult.isHandoff()) {
            log.info("Handoff triggered – session={}", sessionId);
            String handoffMessage = llmAnswer +
                    "\n\n---\n*I've flagged this conversation for a human agent who will follow up shortly.*";
            return ChatResponse.handoff(sessionId, handoffMessage, bestScore);
        }

        return ChatResponse.of(sessionId, llmAnswer, bestScore);
    }
}
