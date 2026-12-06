package com.chatbot.model;

/**
 * Outgoing chat response payload.
 */
public class ChatResponse {

    private String sessionId;
    private String answer;

    /** True when the guardrails blocked the request or triggered a handoff. */
    private boolean blocked;

    /** Set when the confidence is too low and human handoff is recommended. */
    private boolean handoffRequired;

    /** Optional reason when blocked = true or handoffRequired = true. */
    private String reason;

    public ChatResponse() {}

    public static ChatResponse of(String sessionId, String answer) {
        ChatResponse r = new ChatResponse();
        r.sessionId = sessionId;
        r.answer = answer;
        r.blocked = false;
        r.handoffRequired = false;
        return r;
    }

    public static ChatResponse blocked(String sessionId, String reason) {
        ChatResponse r = new ChatResponse();
        r.sessionId = sessionId;
        r.blocked = true;
        r.reason = reason;
        r.answer = "I'm sorry, I can't help with that.";
        return r;
    }

    public static ChatResponse handoff(String sessionId, String answer) {
        ChatResponse r = new ChatResponse();
        r.sessionId = sessionId;
        r.answer = answer;
        r.handoffRequired = true;
        return r;
    }

    public String getSessionId() { return sessionId; }
    public String getAnswer() { return answer; }
    public boolean isBlocked() { return blocked; }
    public boolean isHandoffRequired() { return handoffRequired; }
    public String getReason() { return reason; }

    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public void setAnswer(String answer) { this.answer = answer; }
    public void setBlocked(boolean blocked) { this.blocked = blocked; }
    public void setHandoffRequired(boolean handoffRequired) { this.handoffRequired = handoffRequired; }
    public void setReason(String reason) { this.reason = reason; }
}
