package com.chatbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Binds chatbot.* properties from application.properties.
 */
@Component
@ConfigurationProperties(prefix = "chatbot")
public class ChatbotProperties {

    /** Number of relevant chunks to retrieve from the vector store. */
    private int topK = 5;

    /** Minimum similarity score (0-1) for a chunk to be used in the answer. */
    private double minScore = 0.6;

    /** Sliding-window size for conversation memory (number of messages kept). */
    private int maxMessages = 20;

    public int getTopK() { return topK; }
    public void setTopK(int topK) { this.topK = topK; }

    public double getMinScore() { return minScore; }
    public void setMinScore(double minScore) { this.minScore = minScore; }

    public int getMaxMessages() { return maxMessages; }
    public void setMaxMessages(int maxMessages) { this.maxMessages = maxMessages; }
}
