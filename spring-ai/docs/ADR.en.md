# Architecture Decision Records

[Deutsch](ADR.md) | **English**

## ADR-001: Spring Boot host with Spring AI as the LLM layer

**Status:** Accepted

**Context:** The Spring AI variant should show the idiomatic framework host
without making the agent loop invisible.

**Decision:** Spring Boot 3.5 hosts MVC, DI and `SseEmitter`. Spring AI provides
`ChatModel`/`ChatClient`. The agent core (`core/`, `tools/`, `session/`, `mcp/`)
remains framework-free; `internalToolExecutionEnabled(false)` prevents Spring AI
from executing tools behind the host's back.

**Consequences:** Autoconfiguration, DI and MVC are available; PermissionGate,
limits, retry, stuck detection and persistence stay in the host.

## ADR-002: OpenAI-compatible HTTP protocol

**Status:** Accepted

**Decision:** `/chat/completions` with JSON, tool schemas in the OpenAI
function format, and SSE for streaming.

## ADR-003: Four-tool surface

**Status:** Accepted

**Decision:** `bash`, `read_file`, `write_file`, `search_replace`.
Errors are returned to the model as `ERROR: ...` observations.

## ADR-004: Errors as observations

**Status:** Accepted

**Decision:** Tool errors do not end the loop; they become visible as a tool
result. Only model errors and explicit limits abort the run.

## ADR-005: PermissionGate as a host decision

**Status:** Accepted

**Decision:** PLAN allows read-only tools only, DEFAULT asks for write access
(ASK), YOLO allows everything. Read-only is classified conservatively by tool
name; `search_replace` is not a read-only operation. Approvals are bound to a
hash of the displayed arguments (TOCTOU protection).

## ADR-006: Limits, compaction, stuck detection

**Status:** Accepted

**Decision:** Turn, cost and wall-clock limits; token estimation via
`length / 4`; compaction keeps the system prompt and the tail; three identical
tool signatures in a row count as stuck.

## ADR-007: SQLite for sessions

**Status:** Accepted

**Decision:** `sessions` and `snapshots` as SQLite tables, messages as JSON.
Snapshots enable revert.

## ADR-008: SSE for streaming

**Status:** Accepted

**Decision:** `text/event-stream` via the JDK `HttpServer`, no Spring
`SseEmitter`.

## ADR-009: MCP over HTTP JSON-RPC with trust tiers

**Status:** Accepted

**Decision:** Minimal client for `initialize`, `tools/list`, `tools/call`.
`UNTRUSTED` blocks write actions on the client side.

## ADR-010: Sub-agents with their own context

**Status:** Accepted

**Decision:** Every sub-agent gets a fresh `MinimalHarness`, a tool allowlist
and the parent's permission mode.

## ADR-011: Inbox with STEER/QUEUE

**Status:** Accepted

**Decision:** STEER inserts at the front, QUEUE appends at the end.

## ADR-012: Workspace as tool root

**Status:** Accepted

**Decision:** Each variant has its own `workspace/` directory.
`AGENT_WORKSPACE` or `agent.workspace` configures the root. Relative tool paths,
the `bash` working directory and relative SQLite paths are resolved against this
root. The start scripts export the absolute path.

**Consequences:** Generated files land reproducibly in the workspace without
changing the process CWD. The workspace is a convenience and organization
boundary, not a security sandbox; absolute paths remain possible.

## ADR-013: Audit events and trace IDs

**Status:** Accepted

**Decision:** The harness writes metadata-only events (`trace_id`, `span_id`,
`session_id`, `turn`, `event_type`, `tool_name`, `duration_ms`, `status`,
`error_class`) to SQLite. Prompts, tool arguments and tool outputs are not stored
in `events`. A `trace_id` correlates one run; a `span_id` marks one operation.
External tracing exporters are optional.

**Consequences:** Auditing and debugging are possible without duplicating
conversation content. Sessions and snapshots still contain raw content and need
their own retention and redaction rules.
