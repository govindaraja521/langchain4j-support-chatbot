package com.chatbot;

import com.chatbot.guardrails.GuardrailResult;
import com.chatbot.guardrails.InputGuardrail;
import com.chatbot.guardrails.OutputGuardrail;
import com.chatbot.model.ChatRequest;
import com.chatbot.model.ChatResponse;
import com.chatbot.service.ChatService;
import com.chatbot.service.SupportAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock SupportAssistant assistant;
    @Mock InputGuardrail   inputGuardrail;
    @Mock OutputGuardrail  outputGuardrail;

    @InjectMocks
    ChatService chatService;

    @Test
    void normalMessage_returnsAnswer() {
        when(inputGuardrail.check(any())).thenReturn(GuardrailResult.pass());
        when(assistant.chat(any(), any())).thenReturn("To reset your password, go to Settings...");
        when(outputGuardrail.check(any())).thenReturn(GuardrailResult.pass());

        ChatResponse response = chatService.chat(new ChatRequest("s1", "How do I reset my password?"));

        assertThat(response.isBlocked()).isFalse();
        assertThat(response.isHandoffRequired()).isFalse();
        assertThat(response.getAnswer()).contains("reset your password");
    }

    @Test
    void offTopicMessage_isBlocked() {
        when(inputGuardrail.check(any())).thenReturn(GuardrailResult.block("Off-topic message."));

        ChatResponse response = chatService.chat(new ChatRequest("s2", "What is the bitcoin price?"));

        assertThat(response.isBlocked()).isTrue();
        verify(assistant, never()).chat(any(), any());
    }

    @Test
    void lowConfidenceAnswer_triggersHandoff() {
        when(inputGuardrail.check(any())).thenReturn(GuardrailResult.pass());
        when(assistant.chat(any(), any())).thenReturn("I'm not sure about that.");
        when(outputGuardrail.check(any())).thenReturn(GuardrailResult.handoff());

        ChatResponse response = chatService.chat(new ChatRequest("s3", "Some obscure question"));

        assertThat(response.isHandoffRequired()).isTrue();
    }

    @Test
    void piiInOutput_isBlocked() {
        when(inputGuardrail.check(any())).thenReturn(GuardrailResult.pass());
        when(assistant.chat(any(), any())).thenReturn("Your card 4111-1111-1111-1111 is on file.");
        when(outputGuardrail.check(any())).thenReturn(GuardrailResult.block("PII detected."));

        ChatResponse response = chatService.chat(new ChatRequest("s4", "What card do I have?"));

        assertThat(response.isBlocked()).isTrue();
    }
}
