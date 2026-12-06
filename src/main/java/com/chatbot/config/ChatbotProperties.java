package com.chatbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "chatbot")
public class ChatbotProperties {

    private int    topK        = 5;
    private double minScore    = 0.6;
    private int    maxMessages = 20;
    /** Weight blended toward BM25 vs. vector in RRF merging (reserved for future tuning). */
    private double bm25Weight  = 0.5;

    public int getTopK()                    { return topK; }
    public void setTopK(int topK)           { this.topK = topK; }

    public double getMinScore()             { return minScore; }
    public void setMinScore(double minScore){ this.minScore = minScore; }

    public int getMaxMessages()             { return maxMessages; }
    public void setMaxMessages(int maxMessages){ this.maxMessages = maxMessages; }

    public double getBm25Weight()           { return bm25Weight; }
    public void setBm25Weight(double bm25Weight){ this.bm25Weight = bm25Weight; }
}
