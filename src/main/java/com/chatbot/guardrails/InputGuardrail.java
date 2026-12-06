package com.chatbot.guardrails;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Input guardrail – runs before the message reaches the LLM.
 *
 * Checks:
 *   1. Off-topic detection  – blocks requests unrelated to support topics.
 *   2. Unsafe content       – blocks prompt injection, jailbreak attempts,
 *                             and harmful language patterns.
 *   3. PII in input         – warns when the user sends sensitive data.
 */
@Component
public class InputGuardrail {

    private static final Logger log = LoggerFactory.getLogger(InputGuardrail.class);

    // ── Off-topic keywords (things clearly unrelated to any document) ─────
    private static final List<String> OFF_TOPIC_PATTERNS = List.of(
            "stock price", "weather forecast", "sports score",
            "movie review", "cryptocurrency price", "bitcoin price",
            "lottery", "casino", "gambling"
    );

    // ── Prompt injection / jailbreak patterns ─────────────────────────────────
    private static final List<Pattern> INJECTION_PATTERNS = List.of(
            Pattern.compile("ignore (all |previous |above )?instructions", Pattern.CASE_INSENSITIVE),
            Pattern.compile("you are now", Pattern.CASE_INSENSITIVE),
            Pattern.compile("act as (a |an )?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("disregard (your |all )?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("do anything now", Pattern.CASE_INSENSITIVE),
            Pattern.compile("jailbreak", Pattern.CASE_INSENSITIVE),
            Pattern.compile("<script>", Pattern.CASE_INSENSITIVE)
    );

    // ── PII patterns ──────────────────────────────────────────────────────────
    private static final Pattern CREDIT_CARD = Pattern.compile("\\b\\d{4}[- ]?\\d{4}[- ]?\\d{4}[- ]?\\d{4}\\b");
    private static final Pattern SSN         = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");

    public GuardrailResult check(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return GuardrailResult.block("Empty message.");
        }

        String lower = userMessage.toLowerCase();

        // 1. Prompt injection check
        for (Pattern p : INJECTION_PATTERNS) {
            if (p.matcher(userMessage).find()) {
                log.warn("Input guardrail: prompt injection attempt detected");
                return GuardrailResult.block("Prompt injection detected.");
            }
        }

        // 2. Off-topic check
        for (String keyword : OFF_TOPIC_PATTERNS) {
            if (lower.contains(keyword)) {
                log.info("Input guardrail: off-topic message blocked – keyword: {}", keyword);
                return GuardrailResult.block(
                        "I can only help with support-related questions. " +
                        "Please ask about our products or services.");
            }
        }

        // 3. PII warning (log but don't block – just sanitise)
        if (CREDIT_CARD.matcher(userMessage).find() || SSN.matcher(userMessage).find()) {
            log.warn("Input guardrail: PII detected in user message – consider sanitising");
            return GuardrailResult.warn("PII detected in input.");
        }

        return GuardrailResult.pass();
    }
}
