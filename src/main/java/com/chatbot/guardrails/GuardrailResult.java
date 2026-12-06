package com.chatbot.guardrails;

/**
 * Result returned by input/output guardrail checks.
 */
public class GuardrailResult {

    public enum Status { PASS, WARN, BLOCK, HANDOFF }

    private final Status status;
    private final String message;

    private GuardrailResult(Status status, String message) {
        this.status = status;
        this.message = message;
    }

    public static GuardrailResult pass()                    { return new GuardrailResult(Status.PASS, null); }
    public static GuardrailResult warn(String message)      { return new GuardrailResult(Status.WARN, message); }
    public static GuardrailResult block(String message)     { return new GuardrailResult(Status.BLOCK, message); }
    public static GuardrailResult handoff()                 { return new GuardrailResult(Status.HANDOFF, "Low confidence – human handoff recommended."); }

    public boolean isBlocked()       { return status == Status.BLOCK; }
    public boolean isHandoff()       { return status == Status.HANDOFF; }
    public boolean isPass()          { return status == Status.PASS; }
    public boolean isWarn()          { return status == Status.WARN; }

    public Status getStatus()        { return status; }
    public String getMessage()       { return message; }
}
