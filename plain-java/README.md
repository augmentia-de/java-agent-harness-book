# Mein Coding Agent – Plain Java

**Deutsch** | [English](README.en.md)

Minimaler, nachvollziehbarer Coding-Agent nach den Kapiteln 03–15 des Buchs
„Mein Java Coding Agent“. Reines Java 21, kein Spring, keine versteckte
Agent-Magie.

## Quick Start

```bash
mvn verify
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
# http://localhost:18000
```

Oder aus dem Repository-Root mit der gemeinsamen `.env`:

```bash
./start-plain-java.sh
```

Das Harness läuft dann im Arbeitsverzeichnis `plain-java/workspace/`.
Der Workspace ist über `AGENT_WORKSPACE` bzw. `agent.workspace` konfigurierbar;
auch direkte Maven-Starts verwenden den Wert aus `application.properties`.
Dort liegt bereits das vom Harness erzeugte `HelloWorkspace.java`:

```bash
cd workspace && javac HelloWorkspace.java && java HelloWorkspace
```

Die Workspace-Demo lässt sich mit `demo-ollama.env` und dem lokalen
Ollama-Modell `granite4.2:3b` wiederholen:

```bash
ENV_FILE=demo-ollama.env ./start-plain-java.sh
```

Ohne API-Key läuft das Harness mit `FakeModel`. Für ein echtes
OpenAI-kompatibles Modell:

```bash
export LLM_PROVIDER=openai
export OPENAI_API_KEY=sk-...
export OPENAI_MODEL=gpt-4o-mini
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
```

## Architektur

- `core/` – `Model`, `MinimalHarness`, `ContextDiscovery`, `PermissionGate`,
  `ApprovalHash`, `PendingApprovalStore`, `SubAgent`
- `tools/` – `bash`, `read_file`, `write_file`, `search_replace`
- `model/` – `OpenAiModel` (JDK HttpClient), `FakeModel`
- `session/` – SQLite-Sessions, Snapshots, Inbox (STEER/QUEUE)
- `mcp/` – minimaler JSON-RPC-MCP-Client mit Trust-Tiers
- `web/` – JDK `HttpServer`-Handler, SSE, statische Dateien
- `config/` – `application.properties` plus Umgebungsvariablen

## Logging & Tracing

- SQLite: `workspace/harness.db` mit `sessions`, `snapshots` und `events`
- ASK-Freigaben warten standardmäßig 60 s (`agent.approval-timeout-ms` / `AGENT_APPROVAL_TIMEOUT`); danach fail-closed
- Datei-Logs: `logs/harness.log`, 1 MB Rotation, maximal 10 Archive
- `events` enthält nur Metadaten (`trace_id`, `span_id`, `turn`, `tool_name`, `duration_ms`, `status`, `error_class`)
- Audit-Abfrage: `GET /api/events?limit=50`; die UI zeigt Session-/Trace-ID und die letzten Events
- Keine Prompts oder Tool-Ausgaben in `events`; ein externer Tracing-Exporter ist nicht konfiguriert

## Tests

`mvn verify` führt Unit- und Integrationstests aus und prüft das
JaCoCo-Line-Coverage-Gate (≥ 80 %, ohne Main-Klasse und Web-Handler).

## Dokumentation

- `docs/ADR.md` / `docs/ADR.en.md`
- `docs/ThreatModel.md` / `docs/ThreatModel.en.md`
- `docs/Evaluation.md` / `docs/Evaluation.en.md`

## API

| Endpoint | Zweck |
|---|---|
| `GET /api/health` | Health-Check |
| `GET /api/properties` | Modell-, Limit- und Statusdaten |
| `POST /api/chat` | Agent-Loop mit Tool-Calling |
| `POST/GET /api/chat/stream` | SSE-Streaming (direkte Modellausgabe) |
| `GET /api/context` | AGENTS.md/CLAUDE.md-Discovery |
| `GET /api/events?limit=50` | Audit-Events (Metadaten) |
| `GET /api/approvals` | Offene Freigaben |
| `POST /api/approvals/{id}/decide` | Freigabe entscheiden |
| `GET/POST /api/sessions` | Sessions speichern/laden |
| `GET /api/mcp/status` | MCP-Status |
| `GET/POST /api/subagents` | Sub-Agenten ausführen |
| `POST /api/permissions` | PLAN/DEFAULT/YOLO umschalten |
| `POST /api/reset` | Kontext zurücksetzen |
| `POST /api/compact` | Kompaktierung erzwingen |
