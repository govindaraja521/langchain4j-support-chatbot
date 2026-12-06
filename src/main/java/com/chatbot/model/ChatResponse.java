package com.chatbot.model;

import java.util.List;

/**
 * Outgoing chat response payload.
 */
public class ChatResponse {

    private String sessionId;
    private String answer;
    private boolean blocked;
    private boolean handoffRequired;
    private String reason;

    /** Confidence score 0.0–1.0 based on best retrieval match. -1 if not applicable. */
    private double confidence = -1;

    /** Source citations extracted from the answer (title + page if available). */
    private List<String> sources;

    public ChatResponse() {}

    public static ChatResponse of(String sessionId, String answer, double confidence) {
        ChatResponse r = new ChatResponse();
        r.sessionId       = sessionId;
        r.answer          = answer;
        r.blocked         = false;
        r.handoffRequired = false;
        r.confidence      = Math.round(confidence * 100.0) / 100.0;
        return r;
    }

    public static ChatResponse noContent(String sessionId) {
        ChatResponse r = new ChatResponse();
        r.sessionId       = sessionId;
        r.answer          = "I don't have enough information in my knowledge base to answer that. Please ingest a relevant document first.";
        r.blocked         = false;
        r.handoffRequired = false;
        r.confidence      = 0.0;
        return r;
    }

    public static ChatResponse blocked(String sessionId, String reason) {
        ChatResponse r = new ChatResponse();
        r.sessionId = sessionId;
        r.blocked   = true;
        r.reason    = reason;
        r.answer    = "I'm sorry, I can't help with that.";
        return r;
    }

    public static ChatResponse handoff(String sessionId, String answer, double confidence) {
        ChatResponse r = new ChatResponse();
        r.sessionId       = sessionId;
        r.answer          = answer;
        r.handoffRequired = true;
        r.confidence      = Math.round(confidence * 100.0) / 100.0;
        return r;
    }

    // Getters and setters
    public String getSessionId()            { return sessionId; }
    public String getAnswer()               { return answer; }
    public boolean isBlocked()              { return blocked; }
    public boolean isHandoffRequired()      { return handoffRequired; }
    public String getReason()               { return reason; }
    public double getConfidence()           { return confidence; }
    public List<String> getSources()        { return sources; }

    public void setSessionId(String s)      { this.sessionId = s; }
    public void setAnswer(String a)         { this.answer = a; }
    public void setBlocked(boolean b)       { this.blocked = b; }
    public void setHandoffRequired(boolean h){ this.handoffRequired = h; }
    public void setReason(String r)         { this.reason = r; }
    public void setConfidence(double c)     { this.confidence = c; }
    public void setSources(List<String> s)  { this.sources = s; }
}
