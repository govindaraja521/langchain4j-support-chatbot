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
 *   InputGuardrail  (off-topic / injection / PII check)
 *       ↓
 *   SupportAssistant.chat()  (RAG retrieval + LLM)
 *       ↓
 *   OutputGuardrail  (PII leakage / low-confidence / competitor check)
 *       ↓
 *   ChatResponse  (answer | blocked | handoff)
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final SupportAssistant assistant;
    private final InputGuardrail inputGuardrail;
    private final OutputGuardrail outputGuardrail;

    public ChatService(SupportAssistant assistant,
                       InputGuardrail inputGuardrail,
                       OutputGuardrail outputGuardrail) {
        this.assistant = assistant;
        this.inputGuardrail = inputGuardrail;
        this.outputGuardrail = outputGuardrail;
    }

    public ChatResponse chat(ChatRequest request) {
        String sessionId = request.getSessionId();
        String userMessage = request.getMessage();

        log.debug("Chat request – session={} message='{}'", sessionId, userMessage);

        // ── 1. Input guardrail ────────────────────────────────────────────────
        GuardrailResult inputResult = inputGuardrail.check(userMessage);
        if (inputResult.isBlocked()) {
            log.info("Input blocked – session={} reason='{}'", sessionId, inputResult.getMessage());
            return ChatResponse.blocked(sessionId, inputResult.getMessage());
        }

        // ── 2. LLM + RAG ─────────────────────────────────────────────────────
        String llmAnswer;
        try {
            llmAnswer = assistant.chat(sessionId, userMessage);
        } catch (Exception e) {
            log.error("LLM call failed – session={}", sessionId, e);
            return ChatResponse.blocked(sessionId, "Service temporarily unavailable. Please try again.");
        }

        // ── 3. Output guardrail ───────────────────────────────────────────────
        GuardrailResult outputResult = outputGuardrail.check(llmAnswer);

        if (outputResult.isBlocked()) {
            log.warn("Output blocked – session={} reason='{}'", sessionId, outputResult.getMessage());
            return ChatResponse.blocked(sessionId, outputResult.getMessage());
        }

        if (outputResult.isHandoff()) {
            log.info("Handoff triggered – session={}", sessionId);
            String handoffMessage = llmAnswer +
                    "\n\n---\n*I've flagged this conversation for a human agent who will follow up shortly.*";
            return ChatResponse.handoff(sessionId, handoffMessage);
        }

        return ChatResponse.of(sessionId, llmAnswer);
    }
}
