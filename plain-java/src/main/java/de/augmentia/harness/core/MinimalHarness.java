package de.augmentia.harness.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.tools.Tools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The agent loop. It is deliberately small but covers limits, retries,
 * compaction, stuck detection, malformed handling and the permission gate.
 *
 * <p>One loop iteration is: check limits, maybe compact, ask the model, append
 * the assistant message, then execute every requested tool call and append its
 * result. The loop stops on a final text answer or on a hard safety limit.</p>
 */
public class MinimalHarness {
    private static final Logger log = LoggerFactory.getLogger(MinimalHarness.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Three identical tool signatures in a row are considered a loop. */
    private static final int STUCK_THRESHOLD = 3;
    /** Three consecutive empty/error turns abort the run. */
    private static final int MAX_CONSECUTIVE_MALFORMED = 3;

    private final Model model;
    private final Tools tools;
    private final int maxTurns;
    private final double maxCost;
    private final int compactAtTokens;
    private final long wallClockMaxMs;
    private final int maxRetries;
    private final long retryBackoffMs;

    private PermissionGate permissionGate;
    private volatile PermissionGate.ApprovalHandler approvalHandler;
    private volatile Consumer<HarnessEvent> eventSink;
    private volatile String sessionId = UUID.randomUUID().toString();
    private volatile String traceId = newTraceId();

    /**
     * Conversation history in OpenAI wire format. Copy-on-write keeps status
     * and UI reads non-blocking while a chat is waiting for approval.
     */
    private final List<Map<String, Object>> messages = new CopyOnWriteArrayList<>();
    /** Signatures of the most recent tool calls for stuck detection. */
    private final Deque<String> recentCallSignatures = new ArrayDeque<>();

    // Status fields are volatile so UI polling stays responsive while chat()
    // holds the harness monitor and waits for an approval decision.
    private volatile int nTurns;
    private volatile double cost;
    private volatile int tokens;
    private volatile int lastRetries;
    private volatile String lastError = "";
    private volatile int consecutiveMalformed;
    private volatile String state = "idle";
    private volatile String permissionMode;
    private volatile Path cwd = Path.of(".");
    private long startedAt = System.currentTimeMillis();

    public MinimalHarness(Model model) {
        this(model, new Tools(), 25, 1.0, 50_000, 0, 3, 1_000,
                PermissionGate.of(PermissionGate.Mode.DEFAULT));
    }

    public MinimalHarness(Model model, int maxTurns, double maxCost, int compactAtTokens) {
        this(model, new Tools(), maxTurns, maxCost, compactAtTokens, 0, 3, 1_000,
                PermissionGate.of(PermissionGate.Mode.DEFAULT));
    }

    public MinimalHarness(Model model, Tools tools, int maxTurns, double maxCost) {
        this(model, tools, maxTurns, maxCost, 50_000, 0, 3, 1_000,
                PermissionGate.of(PermissionGate.Mode.DEFAULT));
    }

    public MinimalHarness(Model model, Tools tools, int maxTurns, double maxCost,
                          PermissionGate permissionGate) {
        this(model, tools, maxTurns, maxCost, 50_000, 0, 3, 1_000, permissionGate);
    }

    public MinimalHarness(Model model, Tools tools, int maxTurns, double maxCost,
                          int compactAtTokens, long wallClockMaxMs,
                          int maxRetries, long retryBackoffMs,
                          PermissionGate permissionGate) {
        this.model = Objects.requireNonNull(model, "model");
        this.tools = tools == null ? new Tools() : tools;
        this.maxTurns = maxTurns;
        this.maxCost = maxCost;
        this.compactAtTokens = compactAtTokens;
        this.wallClockMaxMs = wallClockMaxMs;
        this.maxRetries = Math.max(0, maxRetries);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
        setPermissionGate(permissionGate == null
                ? PermissionGate.of(PermissionGate.Mode.DEFAULT)
                : permissionGate);
    }

    /**
     * One-shot run: clears the previous conversation, builds a fresh system
     * prompt and executes until the model returns a final answer.
     */
    public synchronized String run(String task) {
        reset();
        traceId = newTraceId();
        state = "running";
        long runStarted = System.currentTimeMillis();
        emit("run_start", "", 0, "started", "");
        messages.add(Map.of("role", "system", "content", systemMessage()));
        messages.add(Map.of("role", "user", "content", task == null ? "" : task));
        try {
            String result = loop();
            emit("run_end", "", System.currentTimeMillis() - runStarted, "ok", "");
            return result;
        } catch (RuntimeException e) {
            emit("run_end", "", System.currentTimeMillis() - runStarted, "error",
                    e.getClass().getSimpleName());
            throw e;
        } finally {
            state = "idle";
        }
    }

    /**
     * Interactive chat: keeps the history across calls. The system prompt is
     * created only for the first message.
     */
    public synchronized String chat(String userMessage) {
        traceId = newTraceId();
        state = "running";
        long runStarted = System.currentTimeMillis();
        emit("run_start", "", 0, "started", "");
        if (messages.isEmpty()) {
            messages.add(Map.of("role", "system", "content", systemMessage()));
            startedAt = System.currentTimeMillis();
        }
        messages.add(Map.of("role", "user", "content", userMessage == null ? "" : userMessage));
        try {
            String result = loop();
            emit("run_end", "", System.currentTimeMillis() - runStarted, "ok", "");
            return result;
        } catch (RuntimeException e) {
            emit("run_end", "", System.currentTimeMillis() - runStarted, "error",
                    e.getClass().getSimpleName());
            throw e;
        } finally {
            state = "idle";
        }
    }

    /**
     * Core loop. Every branch either returns a final answer or throws a clear
     * safety-limit exception; tool errors themselves never abort the run.
     */
    private String loop() {
        while (true) {
            // Safety checks happen before spending more tokens.
            checkLimits();
            maybeCompact(false);

            Model.Response response;
            long modelStarted = System.currentTimeMillis();
            try {
                response = completeWithRetry(messages, tools.schemas());
                emit("model_call", "", System.currentTimeMillis() - modelStarted, "ok", "");
            } catch (RuntimeException e) {
                emit("model_call", "", System.currentTimeMillis() - modelStarted, "error",
                        e.getClass().getSimpleName());
                throw e;
            }
            nTurns++;
            cost += response.cost();
            tokens += response.tokens();

            // The assistant message must be added before tool results so the
            // next request contains a valid tool_call/tool pair.
            Map<String, Object> assistant = new LinkedHashMap<>();
            assistant.put("role", "assistant");
            assistant.put("content", response.content());
            if (!response.toolCalls().isEmpty()) {
                assistant.put("tool_calls", toApiToolCalls(response.toolCalls()));
            }
            messages.add(assistant);

            Decision decision = classify(response);
            if (decision instanceof Decision.FinalResponse finalResponse) {
                consecutiveMalformed = 0;
                recentCallSignatures.clear();
                return finalResponse.content();
            }
            if (decision instanceof Decision.Clarification) {
                // Empty answers are malformed, but we give the model a chance
                // to correct itself until the hard limit is reached.
                consecutiveMalformed++;
                if (consecutiveMalformed >= MAX_CONSECUTIVE_MALFORMED) {
                    emit("malformed", "", 0, "error", "MalformedLimit");
                    throw new IllegalStateException("malformed_limit_reached");
                }
                messages.add(Map.of("role", "user", "content",
                        "Your last answer was empty. Reply with text or a valid tool call."));
                continue;
            }

            // Tool errors are counted below; only a successful tool call or a
            // final response resets the malformed counter.

            for (Model.ToolCall call : response.toolCalls()) {
                Map<String, Object> safeArgs = call.args() == null ? Map.of() : call.args();
                boolean denied = false;
                String out;
                String errorClass = "";
                long toolStarted = System.currentTimeMillis();

                // The host, not the model, decides whether a tool may run.
                PermissionGate.Decision gateDecision = permissionGate.check(call.name(), safeArgs);
                boolean allowed = switch (gateDecision) {
                    case ALLOW -> true;
                    case DENY -> false;
                    case ASK -> requestApproval(call);
                };

                if (!allowed) {
                    out = "ERROR: permission denied for " + call.name();
                    denied = true;
                    errorClass = "PermissionDenied";
                } else {
                    try {
                        out = tools.dispatch(call.name(), safeArgs);
                    } catch (Exception e) {
                        // Error-as-observation: the model sees the failure text.
                        out = "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
                        errorClass = e.getClass().getSimpleName();
                    }
                }

                if (!denied) {
                    if (out.startsWith("ERROR:")) {
                        consecutiveMalformed++;
                        if (consecutiveMalformed >= MAX_CONSECUTIVE_MALFORMED) {
                            emit("malformed", call.name(), 0, "error", "MalformedLimit");
                            throw new IllegalStateException("malformed_limit_reached");
                        }
                        if (errorClass.isBlank()) {
                            errorClass = "ToolError";
                        }
                    } else {
                        consecutiveMalformed = 0;
                    }
                }

                // Stuck detection uses name + normalized args + output hash.
                if (recordAndCheckStuck(call, out)) {
                    emit("stuck", call.name(), 0, "error", "StuckDetected");
                    throw new IllegalStateException(
                            "stuck - repeated identical tool call: " + call.name());
                }

                emit("tool_call", call.name(), System.currentTimeMillis() - toolStarted,
                        out.startsWith("ERROR:") ? "error" : "ok", errorClass);
                messages.add(Map.of(
                        "role", "tool",
                        "tool_call_id", call.id(),
                        "content", tools.truncate(out)));
            }
        }
    }

    /**
     * Asks the human for a write operation. Without a handler the answer is
     * "no" (fail closed). The hash comparison closes the TOCTOU window.
     */
    private boolean requestApproval(Model.ToolCall call) {
        PermissionGate.ApprovalHandler handler = approvalHandler;
        if (handler == null) {
            emit("approval_denied", call.name(), 0, "error", "NoApprovalHandler");
            return false; // fail closed
        }
        Map<String, Object> snapshot = call.args() == null ? Map.of() : call.args();
        PermissionGate.ApprovalRequest request =
                PermissionGate.ApprovalRequest.of(call.name(), snapshot);
        long approvalStarted = System.currentTimeMillis();
        emit("approval_request", call.name(), 0, "ask", "");
        boolean approved;
        try {
            approved = handler.approve(request);
        } catch (RuntimeException e) {
            emit("approval_denied", call.name(), System.currentTimeMillis() - approvalStarted,
                    "error", e.getClass().getSimpleName());
            return false;
        }
        long waited = System.currentTimeMillis() - approvalStarted;
        emit(approved ? "approval_granted" : "approval_denied",
                call.name(), waited, approved ? "ok" : "error",
                approved ? "" : "ApprovalDenied");

        // TOCTOU protection: the arguments must still match the displayed request.
        return approved && request.argsHash().equals(ApprovalHash.of(call.name(), call.args()));
    }

    /** Enforces turn, cost and wall-clock budgets before the next model call. */
    private void checkLimits() {
        if (maxTurns > 0 && nTurns >= maxTurns) {
            emit("limit", "", 0, "error", "max_turns");
            throw new IllegalStateException("max_turns=" + maxTurns);
        }
        if (maxCost > 0 && cost >= maxCost) {
            emit("limit", "", 0, "error", "max_cost");
            throw new IllegalStateException("max_cost=$" + maxCost);
        }
        if (wallClockMaxMs > 0 && System.currentTimeMillis() - startedAt >= wallClockMaxMs) {
            emit("limit", "", 0, "error", "wall_clock_cap");
            throw new IllegalStateException("wall_clock_cap=" + wallClockMaxMs + "ms");
        }
    }

    /**
     * Cheap token estimate: four characters per token. It is intentionally
     * approximate; compaction only needs a reliable order of magnitude.
     */
    private int tokenEstimate() {
        return messages.stream()
                .mapToInt(message -> ("" + message).length() / 4)
                .sum();
    }

    /**
     * Replaces the middle of the conversation with a model-generated summary.
     * The original system prompt and the most recent ~30% are preserved.
     */
    private void maybeCompact(boolean force) {
        if (!force && tokenEstimate() < compactAtTokens) {
            return;
        }
        if (messages.size() <= 2) {
            return;
        }

        // Never lose the system prompt: it contains the AGENTS.md rules.
        Map<String, Object> systemMessage = messages.get(0);
        List<Map<String, Object>> snapshot = new ArrayList<>(messages);
        snapshot.add(Map.of("role", "user", "content",
                "Summarize the conversation. Preserve decisions and unresolved issues."));

        // The summary itself costs tokens and counts against the budget.
        long compactionStarted = System.currentTimeMillis();
        Model.Response summaryResponse = completeWithRetry(snapshot, List.of());
        nTurns++;
        cost += summaryResponse.cost();
        tokens += summaryResponse.tokens();
        emit("compaction", "", System.currentTimeMillis() - compactionStarted, "ok", "");

        int keep = Math.max(4, (int) (messages.size() * 0.30));
        int keepFrom = Math.max(1, messages.size() - keep);

        // Do not start between an assistant tool_calls message and its tool results.
        while (keepFrom < messages.size()
                && "tool".equals(messages.get(keepFrom).get("role"))) {
            keepFrom++;
        }
        List<Map<String, Object>> kept = new ArrayList<>(
                messages.subList(keepFrom, messages.size()));

        String summary = summaryResponse.content().isBlank()
                ? "Summary unavailable."
                : summaryResponse.content();

        messages.clear();
        messages.add(systemMessage);
        messages.add(Map.of("role", "assistant", "content", summary));
        messages.addAll(kept);
    }

    /**
     * Retries transient model errors with exponential backoff.
     *
     * <p>{@code maxRetries} means retries after the initial attempt, so
     * {@code maxRetries=3} allows up to four total calls.</p>
     */
    private Model.Response completeWithRetry(List<Map<String, Object>> requestMessages,
                                             List<Map<String, Object>> requestTools) {
        int attempt = 1;
        while (true) {
            try {
                Model.Response response = model.complete(requestMessages, requestTools);
                lastRetries = attempt - 1;
                lastError = "";
                return response;
            } catch (NonRetryableException e) {
                // Authentication/configuration errors will not improve on retry.
                lastError = e.getMessage();
                throw e;
            } catch (RetryableException e) {
                if (attempt > maxRetries) {
                    lastError = e.getMessage();
                    throw e;
                }
                emit("retry", "", 0, "retry", e.getClass().getSimpleName());
                log.info("Retryable LLM error (attempt {}/{}): {}", attempt, maxRetries, e.getMessage());
                sleepBackoff(attempt);
                attempt++;
            } catch (Exception e) {
                // Unknown errors are treated as transient; the next attempt may succeed.
                if (attempt > maxRetries) {
                    lastError = e.getMessage();
                    throw new RetryableException("LLM error: " + e.getMessage(), e);
                }
                emit("retry", "", 0, "retry", e.getClass().getSimpleName());
                log.info("LLM error (attempt {}/{}): {}", attempt, maxRetries, e.getMessage());
                sleepBackoff(attempt);
                attempt++;
            }
        }
    }

    /** Exponential backoff capped at 2^10 to avoid absurd sleeps. */
    private void sleepBackoff(int attempt) {
        long backoff = retryBackoffMs * (1L << Math.min(attempt - 1, 10));
        try {
            Thread.sleep(backoff);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RetryableException("Interrupted during retry backoff", e);
        }
    }

    /** Stable signature for one tool call and its observed output. */
    private String signature(Model.ToolCall call, String output) {
        return call.name()
                + "|" + normalizeArgs(call.args())
                + "|" + Integer.toHexString(Objects.hashCode(output));
    }

    /** Sorts argument keys so equivalent maps produce the same signature. */
    private String normalizeArgs(Map<String, Object> args) {
        try {
            return JSON.writeValueAsString(args == null ? Map.of() : new TreeMap<>(args));
        } catch (Exception e) {
            return String.valueOf(args);
        }
    }

    /** Records a call and reports whether the last three are identical. */
    private boolean recordAndCheckStuck(Model.ToolCall call, String output) {
        recentCallSignatures.addLast(signature(call, output));
        while (recentCallSignatures.size() > STUCK_THRESHOLD) {
            recentCallSignatures.removeFirst();
        }
        if (recentCallSignatures.size() < STUCK_THRESHOLD) {
            return false;
        }
        String last = recentCallSignatures.peekLast();
        return recentCallSignatures.stream().filter(last::equals).count() == STUCK_THRESHOLD;
    }

    /**
     * Converts internal records to the exact OpenAI wire format. The API
     * requires {@code function.arguments} as a JSON string, not a map.
     */
    private static List<Map<String, Object>> toApiToolCalls(List<Model.ToolCall> calls) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Model.ToolCall call : calls) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", call.name());
            function.put("arguments", toJson(call.args()));

            Map<String, Object> apiCall = new LinkedHashMap<>();
            apiCall.put("id", call.id());
            apiCall.put("type", "function");
            apiCall.put("function", function);
            result.add(apiCall);
        }
        return result;
    }

    private static String toJson(Map<String, Object> args) {
        try {
            return JSON.writeValueAsString(args == null ? Map.of() : args);
        } catch (Exception e) {
            return "{}";
        }
    }

    /** System prompt plus discovered AGENTS.md/CLAUDE.md rules. */
    protected String systemMessage() {
        return "You are a SWE agent.\n\n" + ContextDiscovery.discover(cwd);
    }

    /** Small sealed union keeps the loop's branches explicit. */
    sealed interface Decision {
        record FinalResponse(String content) implements Decision {
        }

        record ToolRequest(List<Model.ToolCall> calls) implements Decision {
        }

        record Clarification(String question) implements Decision {
        }
    }

    static Decision classify(Model.Response response) {
        if (!response.toolCalls().isEmpty()) {
            return new Decision.ToolRequest(response.toolCalls());
        }
        if (response.content() != null && !response.content().isBlank()) {
            return new Decision.FinalResponse(response.content());
        }
        return new Decision.Clarification("Empty or invalid response");
    }

    /** Clears conversation and all per-run counters. */
    public synchronized void reset() {
        messages.clear();
        nTurns = 0;
        cost = 0.0;
        tokens = 0;
        lastRetries = 0;
        lastError = "";
        consecutiveMalformed = 0;
        recentCallSignatures.clear();
        state = "idle";
        startedAt = System.currentTimeMillis();
    }

    /**
     * Loads a persisted session. Usage counters start fresh because they are
     * not part of the session snapshot.
     */
    public synchronized void setMessages(List<Map<String, Object>> newMessages) {
        messages.clear();
        if (newMessages != null) {
            messages.addAll(newMessages);
        }
        nTurns = 0;
        cost = 0.0;
        tokens = 0;
        lastRetries = 0;
        lastError = "";
        consecutiveMalformed = 0;
        recentCallSignatures.clear();
        state = "idle";
        startedAt = System.currentTimeMillis();
    }

    /** Forces compaction regardless of the token threshold. */
    public synchronized void compactNow() {
        maybeCompact(true);
    }

    public int getTokenEstimate() {
        return tokenEstimate();
    }

    /** Wires the audit event sink (for example the SQLite event store). */
    public void setEventSink(Consumer<HarnessEvent> sink) {
        this.eventSink = sink;
    }

    /** Associates subsequent audit events with a persisted session. */
    public void setSessionId(String id) {
        if (id != null && !id.isBlank()) {
            this.sessionId = id;
        }
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getTraceId() {
        return traceId;
    }

    /**
     * Emits a metadata-only audit event and a structured SLF4J line.
     * Prompt text, tool arguments and tool outputs are deliberately omitted.
     */
    private void emit(String type, String toolName, long durationMs,
                      String status, String errorClass) {
        HarnessEvent event = new HarnessEvent(
                System.currentTimeMillis(),
                traceId,
                newSpanId(),
                sessionId,
                nTurns,
                type,
                toolName,
                durationMs,
                status,
                errorClass);
        if ("retry".equals(type) || "stuck".equals(type)
                || "malformed".equals(type) || "limit".equals(type)
                || "approval_granted".equals(type) || "approval_denied".equals(type)) {
            log.info("event={} trace={} session={} turn={} tool={} duration={}ms status={} error={}",
                    type, traceId, sessionId, nTurns, toolName, durationMs, status, errorClass);
        } else {
            log.debug("event={} trace={} session={} turn={} tool={} duration={}ms status={} error={}",
                    type, traceId, sessionId, nTurns, toolName, durationMs, status, errorClass);
        }
        Consumer<HarnessEvent> sink = eventSink;
        if (sink != null) {
            try {
                sink.accept(event);
            } catch (Exception e) {
                log.warn("Could not persist audit event {}: {}", type, e.getMessage());
            }
        }
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String newSpanId() {
        return newTraceId().substring(0, 16);
    }

    public List<Map<String, Object>> getMessages() {
        return List.copyOf(messages);
    }

    public int getNTurns() {
        return nTurns;
    }

    public double getCost() {
        return cost;
    }

    public int getTokens() {
        return tokens;
    }

    public int getLastRetries() {
        return lastRetries;
    }

    public String getLastError() {
        return lastError;
    }

    public int getConsecutiveMalformed() {
        return consecutiveMalformed;
    }

    public String getState() {
        return state;
    }

    public String getPermissionMode() {
        return permissionMode;
    }

    public synchronized void setPermissionGate(PermissionGate gate) {
        this.permissionGate = gate == null
                ? PermissionGate.of(PermissionGate.Mode.DEFAULT)
                : gate;
        this.permissionMode = this.permissionGate.mode() == null
                ? "CUSTOM"
                : this.permissionGate.mode().name();
    }

    public void setApprovalHandler(PermissionGate.ApprovalHandler handler) {
        this.approvalHandler = handler;
    }

    public synchronized void setCwd(Path cwd) {
        this.cwd = cwd == null ? Path.of(".") : cwd;
    }

    public Path getCwd() {
        return cwd;
    }
}
