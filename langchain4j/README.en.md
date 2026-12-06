# My Coding Agent – LangChain4j

[Deutsch](README.md) | **English**

A minimal, traceable coding agent following chapters 03A–15A of the book
“Mein Java Coding Agent”. Plain-Java host (`HttpServer`), LangChain4j as the
LLM and tool layer.

## Quick Start

```bash
mvn verify
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
# http://localhost:18000
```

Or from the repository root with the shared `.env`:

```bash
./start-langchain4j.sh
```

The harness then uses `langchain4j/workspace/` as its workspace. The workspace is
configurable through `AGENT_WORKSPACE` or `agent.workspace`; direct Maven starts
also use the value from `application.properties`. The workspace already contains
the harness-generated `HelloWorkspace.java`:

```bash
cd workspace && javac HelloWorkspace.java && java HelloWorkspace
```

The workspace demo can be repeated with `demo-ollama.env` and the local Ollama
model `granite4.2:3b`:

```bash
ENV_FILE=demo-ollama.env ./start-langchain4j.sh
```

Without an API key, the harness uses `FakeModel`. For a real OpenAI-compatible
model:

```bash
export LLM_PROVIDER=openai
export OPENAI_API_KEY=sk-...
export OPENAI_MODEL=gpt-4o-mini
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
```

## LangChain4j Integration

- `LangChain4jModel` implements the host `Model` port and uses
  `OpenAiChatModel` / `OpenAiStreamingChatModel`.
- Tool schemas are translated to `ToolSpecification`/`JsonObjectSchema`.
- `ToolExecutionRequest` answers are translated back into host `ToolCall`
  records.
- `FileSystemTools` demonstrates the `@Tool` variant;
  `LangChain4jAssistantFactory` builds an `AiServices` assistant for examples.
- PermissionGate, limits, retry, stuck detection, persistence, MCP and
  sub-agents remain in the plain Java host.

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

See the plain-java project's `README.md`; the HTTP endpoints are identical,
only the model adapter differs.
