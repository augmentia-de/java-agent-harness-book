# Evaluation

[Deutsch](Evaluation.md) | **English**

## Test strategy

- Unit tests for loop, tools, parser, limits, PermissionGate, SessionStore,
  MCP and sub-agents.
- Stub tests for MCP HTTP with `com.sun.net.httpserver.HttpServer` and a fake
  `ChatModel` for the LangChain4j adapter.
- Integration test with a real `HttpServer` on port `0` and
  `java.net.http.HttpClient`.
- Workspace demo: `workspace/HelloWorkspace.java` was verified with `javac` and
  `java`.

## Test inventory

| Test class | Focus |
|---|---|
| `LangChain4jModelTest` | Adapter, ToolSpecification conversion, streaming, errors |
| `ToolsTest` | Tool surface, errors, truncation |
| `MinimalHarnessTest` | Loop, limits, retry, compaction, stuck, permission, audit events |
| `RetryTest` | Non-retryable errors and error-as-observation |
| `LimitsTest` | Turns, cost, compaction |
| `StuckTest` | Stuck detection and malformed handling |
| `StreamingTest` | FakeModel streaming |
| `ContextDiscoveryTest` | AGENTS.md and Git-root boundary |
| `PermissionGateTest` | PLAN/DEFAULT/YOLO |
| `ApprovalTest` | Approval hash and pending approvals |
| `PersistenceTest` | SQLite, snapshots, inbox, audit events |
| `McpClientTest` | JSON-RPC and trust tiers |
| `SubAgentTest` | Own context, allowlist, parallelism |
| `IntegrationTest` | HTTP endpoints incl. `/api/events` |
| `AppConfigTest` | Properties and configuration defaults |

## Metrics

- Success rate and aborts per task
- Tokens and cost per turn (cumulative in the property panel)
- Retries, stuck counter, last error
- JaCoCo line coverage (gate: ≥ 80 %, excluding the main class and web handlers)
