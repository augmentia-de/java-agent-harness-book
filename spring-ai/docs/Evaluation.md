# Evaluation

**Deutsch** | [English](Evaluation.en.md)

## Teststrategie

- Unit-Tests für Loop, Tools, Parser, Limits, PermissionGate, SessionStore,
  MCP und Sub-Agenten.
- Stub-Tests für MCP-HTTP mit `com.sun.net.httpserver.HttpServer`.
- `@SpringBootTest` mit Zufallsport und `TestRestTemplate` für die
  MVC-Schicht und den echten Spring-Kontext.

- Workspace-Demo: `workspace/HelloWorkspace.java` wurde mit `javac` und `java` verifiziert.

## Testinventar

| Testklasse | Schwerpunkt |
|---|---|
| `SpringAiModelTest` | ChatModel-Adapter, ToolCallback, Streaming, Fehler |
| `ToolsTest` | Tool-Surface, Fehler, Truncation |
| `MinimalHarnessTest` | Loop, Limits, Retry, Compaction, Stuck, Permission, Audit-Events |
| `RetryTest` | Nicht-retrybare Fehler und Error-as-Observation |
| `LimitsTest` | Turns, Kosten, Compaction |
| `StuckTest` | Stuck-Detection und Malformed-Handling |
| `StreamingTest` | FakeModel-Streaming |
| `ContextDiscoveryTest` | AGENTS.md und Git-Root-Grenze |
| `PermissionGateTest` | PLAN/DEFAULT/YOLO |
| `ApprovalTest` | Approval-Hash und Pending-Freigaben |
| `PersistenceTest` | SQLite, Snapshots, Inbox, Audit-Events |
| `McpClientTest` | JSON-RPC und Trust-Tiers |
| `SubAgentTest` | eigener Kontext, Allowlist, Parallelität |
| `IntegrationTest` | Spring-Boot-Kontext und HTTP-Endpunkte |
| `AppConfigTest` | Properties und Konfigurationsdefaults |

## Metriken

- Erfolgsrate und Abbrüche pro Aufgabe
- Tokens und Kosten pro Turn (kumuliert im Property Panel)
- Retries, Stuck-Zähler, letzter Fehler
- JaCoCo-Line-Coverage (Gate: ≥ 80 %, Main-Klasse, Controller und
  `BeanConfig` ausgenommen)
