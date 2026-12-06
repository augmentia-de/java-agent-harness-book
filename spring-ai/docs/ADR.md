# Architecture Decision Records

**Deutsch** | [English](ADR.en.md)

## ADR-001: Spring-Boot-Host mit Spring AI als LLM-Schicht

**Status:** Akzeptiert

**Kontext:** Die Spring-AI-Variante soll den idiomatischen Framework-Host zeigen,
ohne den Agent-Loop unsichtbar zu machen.

**Entscheidung:** Spring Boot 3.5 hostet MVC, DI und `SseEmitter`. Spring AI
liefert `ChatModel`/`ChatClient`. Der Agent-Kern (`core/`, `tools/`, `session/`,
`mcp/`) bleibt frameworkfrei; `internalToolExecutionEnabled(false)` verhindert
eine versteckte Tool-Ausführung durch Spring AI.

**Konsequenzen:** Autoconfiguration, DI und MVC sind verfügbar; PermissionGate,
Limits, Retry, Stuck-Detection und Persistenz bleiben im Host.

## ADR-002: OpenAI-kompatibles HTTP-Protokoll

**Status:** Akzeptiert

**Entscheidung:** `/chat/completions` mit JSON, Tool-Schemas im
OpenAI-Funktionsformat und SSE für Streaming.

## ADR-003: Vier-Tool-Surface

**Status:** Akzeptiert

**Entscheidung:** `bash`, `read_file`, `write_file`, `search_replace`.
Fehler werden als `ERROR: ...`-Beobachtung an das Modell zurückgegeben.

## ADR-004: Fehler als Beobachtung

**Status:** Akzeptiert

**Entscheidung:** Tool-Fehler beenden den Loop nicht, sondern werden als
Tool-Ergebnis sichtbar. Nur Modellfehler und explizite Limits brechen ab.

## ADR-005: PermissionGate als Host-Entscheidung

**Status:** Akzeptiert

**Entscheidung:** PLAN erlaubt nur Read-only-Tools, DEFAULT fragt bei
Schreibzugriffen nach (ASK), YOLO erlaubt alles. Read-only wird konservativ
über den Tool-Namen klassifiziert; `search_replace` ist keine Read-only-Operation.
Freigaben sind an einen Hash der angezeigten Argumente gebunden (TOCTOU-Schutz).

## ADR-006: Limits, Kompaktierung, Stuck-Detection

**Status:** Akzeptiert

**Entscheidung:** Turn-, Kosten- und Wanduhrlimits; Token-Schätzung über
`length / 4`; Kompaktierung behält System-Prompt und Tail; drei identische
Tool-Signaturen in Folge gelten als Stuck.

## ADR-007: SQLite für Sessions

**Status:** Akzeptiert

**Entscheidung:** `sessions` und `snapshots` als SQLite-Tabellen, Nachrichten
als JSON. Snapshots erlauben Revert.

## ADR-008: SSE für Streaming

**Status:** Akzeptiert

**Entscheidung:** `text/event-stream` über den JDK-`HttpServer`, kein
Spring `SseEmitter`.

## ADR-009: MCP über HTTP JSON-RPC mit Trust-Tiers

**Status:** Akzeptiert

**Entscheidung:** Minimaler Client für `initialize`, `tools/list`,
`tools/call`. `UNTRUSTED` blockiert Schreibaktionen clientseitig.

## ADR-010: Sub-Agenten mit eigenem Kontext

**Status:** Akzeptiert

**Entscheidung:** Jeder Sub-Agent erhält einen frischen `MinimalHarness`,
eine Tool-Allowlist und den Permission-Modus des Eltern-Agenten.

## ADR-011: Inbox mit STEER/QUEUE

**Status:** Akzeptiert

**Entscheidung:** STEER reiht vorne ein, QUEUE hinten.

## ADR-012: Workspace als Tool-Wurzel

**Status:** Akzeptiert

**Entscheidung:** Jede Variante besitzt ein eigenes `workspace/`-Verzeichnis.
`AGENT_WORKSPACE` bzw. `agent.workspace` konfiguriert die Wurzel. Relative
Tool-Pfade, das Arbeitsverzeichnis von `bash` und relative SQLite-Pfade werden
gegen diese Wurzel aufgelöst. Die Startskripte exportieren den absoluten Pfad.

**Konsequenzen:** Generierte Dateien landen reproduzierbar im Workspace, ohne
den Prozess-CWD zu ändern. Der Workspace ist eine Komfort- und Ordnungsgrenze,
keine Sicherheits-Sandbox; absolute Pfade bleiben möglich.

## ADR-013: Audit-Events und Trace-IDs

**Status:** Akzeptiert

**Entscheidung:** Der Harness schreibt metadata-only Events (`trace_id`, `span_id`,
`session_id`, `turn`, `event_type`, `tool_name`, `duration_ms`, `status`,
`error_class`) in SQLite. Prompts, Tool-Argumente und Tool-Ausgaben werden nicht
in `events` gespeichert. Eine `trace_id` korreliert einen Lauf, eine `span_id`
eine Operation. Externe Tracing-Exporter sind optional.

**Konsequenzen:** Audit und Debugging sind möglich, ohne Gesprächsinhalte zu
duplizieren. Sessions und Snapshots enthalten weiterhin Rohinhalte und brauchen
eigene Retention- und Redaction-Regeln.
