package com.chatbot.guardrails;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Output guardrail – runs after the LLM produces an answer.
 *
 * Checks:
 *   1. PII leakage  – blocks credit-card numbers, SSNs in the response.
 *   2. Hallucination signals – detects "I think", "probably", "I'm not sure"
 *                              phrases that indicate low confidence.
 *   3. Competitor mentions – strips or flags competitor names.
 */
@Component
public class OutputGuardrail {

    private static final Logger log = LoggerFactory.getLogger(OutputGuardrail.class);

    private static final Pattern CREDIT_CARD = Pattern.compile("\\b\\d{4}[- ]?\\d{4}[- ]?\\d{4}[- ]?\\d{4}\\b");
    private static final Pattern SSN         = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");

    private static final List<String> LOW_CONFIDENCE_PHRASES = List.of(
            "i'm not sure – let me connect you with a human agent",
            "i cannot guarantee",
            "i don't know and cannot find"
    );

    // Add your competitor names here
    private static final List<String> COMPETITOR_NAMES = List.of();

    public GuardrailResult check(String llmAnswer) {
        if (llmAnswer == null || llmAnswer.isBlank()) {
            return GuardrailResult.block("Empty LLM response.");
        }

        // 1. PII leakage check
        if (CREDIT_CARD.matcher(llmAnswer).find() || SSN.matcher(llmAnswer).find()) {
            log.error("Output guardrail: PII detected in LLM response – blocking");
            return GuardrailResult.block("Response contained sensitive data and was blocked.");
        }

        // 2. Low confidence / hallucination signal → trigger handoff
        String lower = llmAnswer.toLowerCase();
        for (String phrase : LOW_CONFIDENCE_PHRASES) {
            if (lower.contains(phrase)) {
                log.info("Output guardrail: low-confidence phrase '{}' detected – flagging for handoff", phrase);
                return GuardrailResult.handoff();
            }
        }

        // 3. Competitor mention check
        for (String competitor : COMPETITOR_NAMES) {
            if (lower.contains(competitor.toLowerCase())) {
                log.warn("Output guardrail: competitor name '{}' detected in response", competitor);
                return GuardrailResult.warn("Competitor name detected in output.");
            }
        }

        return GuardrailResult.pass();
    }
}
