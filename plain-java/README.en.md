# My Coding Agent – Plain Java

[Deutsch](README.md) | **English**

A minimal, traceable coding agent following chapters 03–15 of the book
“Mein Java Coding Agent”. Pure Java 21, no Spring, no hidden agent magic.

## Quick Start

```bash
mvn verify
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
# http://localhost:18000
```

Or from the repository root with the shared `.env`:

```bash
./start-plain-java.sh
```

The harness then uses `plain-java/workspace/` as its workspace. The workspace is
configurable through `AGENT_WORKSPACE` or `agent.workspace`; direct Maven starts
also use the value from `application.properties`. The workspace already contains
the harness-generated `HelloWorkspace.java`:

```bash
cd workspace && javac HelloWorkspace.java && java HelloWorkspace
```

The workspace demo can be repeated with `demo-ollama.env` and the local Ollama
model `granite4.2:3b`:

```bash
ENV_FILE=demo-ollama.env ./start-plain-java.sh
```

Without an API key, the harness uses `FakeModel`. For a real OpenAI-compatible
model:

```bash
export LLM_PROVIDER=openai
export OPENAI_API_KEY=sk-...
export OPENAI_MODEL=gpt-4o-mini
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
```

## Architecture

- `core/` – `Model`, `MinimalHarness`, `ContextDiscovery`, `PermissionGate`,
  `ApprovalHash`, `PendingApprovalStore`, `SubAgent`
- `tools/` – `bash`, `read_file`, `write_file`, `search_replace`
- `model/` – `OpenAiModel` (JDK HttpClient), `FakeModel`
- `session/` – SQLite sessions, snapshots, inbox (STEER/QUEUE)
- `mcp/` – minimal JSON-RPC MCP client with trust tiers
- `web/` – JDK `HttpServer` handlers, SSE, static files
- `config/` – `application.properties` plus environment variables

## Logging & tracing

- SQLite: `workspace/harness.db` with `sessions`, `snapshots` and `events`
- ASK approvals wait 60 s by default (`agent.approval-timeout-ms` / `AGENT_APPROVAL_TIMEOUT`); afterwards they fail closed
- File logs: `logs/harness.log`, 1 MB rotation, at most 10 archives
- `events` stores metadata only (`trace_id`, `span_id`, `turn`, `tool_name`, `duration_ms`, `status`, `error_class`)
- Audit query: `GET /api/events?limit=50`; the UI shows session/trace IDs and the latest events
- No prompts or tool outputs in `events`; no external tracing exporter is configured

## Tests

`mvn verify` runs unit and integration tests and checks the JaCoCo line-coverage
gate (≥ 80 %, excluding the main class and web handlers).

## Documentation

- `docs/ADR.md` / `docs/ADR.en.md`
- `docs/ThreatModel.md` / `docs/ThreatModel.en.md`
- `docs/Evaluation.md` / `docs/Evaluation.en.md`

## API

| Endpoint | Purpose |
|---|---|
| `GET /api/health` | Health check |
| `GET /api/properties` | Model, limit and status data |
| `POST /api/chat` | Agent loop with tool calling |
| `POST/GET /api/chat/stream` | SSE streaming (direct model output) |
| `GET /api/context` | AGENTS.md/CLAUDE.md discovery |
| `GET /api/events?limit=50` | Audit events (metadata) |
| `GET /api/approvals` | Pending approvals |
| `POST /api/approvals/{id}/decide` | Decide an approval |
| `GET/POST /api/sessions` | Save/load sessions |
| `GET /api/mcp/status` | MCP status |
| `GET/POST /api/subagents` | Run sub-agents |
| `POST /api/permissions` | Switch PLAN/DEFAULT/YOLO |
| `POST /api/reset` | Reset the context |
| `POST /api/compact` | Force compaction |
