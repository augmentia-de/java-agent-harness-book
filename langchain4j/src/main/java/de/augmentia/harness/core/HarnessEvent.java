package de.augmentia.harness.core;

/**
 * One structured audit event. Events intentionally contain metadata only:
 * no prompts, no tool arguments and no tool outputs.
 *
 * @param timestamp   epoch millis when the event was emitted
 * @param traceId     trace correlation id for the current run/chat
 * @param spanId      short id for this event/operation
 * @param sessionId   current session id
 * @param turn        model turn number
 * @param type        event type, e.g. run_start, model_call, tool_call, retry
 * @param toolName    tool name for tool events, otherwise empty
 * @param durationMs  measured duration, 0 when not applicable
 * @param status      ok, error, started, retry, ...
 * @param errorClass  exception/error class, otherwise empty
 */
public record HarnessEvent(
        long timestamp,
        String traceId,
        String spanId,
        String sessionId,
        int turn,
        String type,
        String toolName,
        long durationMs,
        String status,
        String errorClass
) {
    public HarnessEvent {
        traceId = traceId == null ? "" : traceId;
        spanId = spanId == null ? "" : spanId;
        sessionId = sessionId == null ? "" : sessionId;
        type = type == null ? "" : type;
        toolName = toolName == null ? "" : toolName;
        status = status == null ? "" : status;
        errorClass = errorClass == null ? "" : errorClass;
    }
}
