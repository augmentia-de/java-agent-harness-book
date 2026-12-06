# Mein Coding Agent – LangChain4j

**Deutsch** | [English](README.en.md)

Minimaler, nachvollziehbarer Coding-Agent nach den Kapiteln 03A–15A des Buchs
„Mein Java Coding Agent“. Plain-Java-Host (`HttpServer`), LangChain4j als
LLM- und Tool-Schicht.

## Quick Start

```bash
mvn verify
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
# http://localhost:18000
```

Oder aus dem Repository-Root mit der gemeinsamen `.env`:

```bash
./start-langchain4j.sh
```

Das Harness läuft dann im Arbeitsverzeichnis `langchain4j/workspace/`.
Der Workspace ist über `AGENT_WORKSPACE` bzw. `agent.workspace` konfigurierbar;
auch direkte Maven-Starts verwenden den Wert aus `application.properties`.
Dort liegt bereits das vom Harness erzeugte `HelloWorkspace.java`:

```bash
cd workspace && javac HelloWorkspace.java && java HelloWorkspace
```

Die Workspace-Demo lässt sich mit `demo-ollama.env` und dem lokalen
Ollama-Modell `granite4.2:3b` wiederholen:

```bash
ENV_FILE=demo-ollama.env ./start-langchain4j.sh
```

Ohne API-Key läuft das Harness mit `FakeModel`. Für ein echtes
OpenAI-kompatibles Modell:

```bash
export LLM_PROVIDER=openai
export OPENAI_API_KEY=sk-...
export OPENAI_MODEL=gpt-4o-mini
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication
```

## LangChain4j-Integration

- `LangChain4jModel` implementiert den Host-Port `Model` und nutzt
  `OpenAiChatModel` / `OpenAiStreamingChatModel`.
- Tool-Schemas werden in `ToolSpecification`/`JsonObjectSchema` übersetzt.
- `ToolExecutionRequest`-Antworten werden in die Host-`ToolCall`-Records
  zurückübersetzt.
- `FileSystemTools` zeigt die `@Tool`-Variante; `LangChain4jAssistantFactory`
  baut einen `AiServices`-Assistant für Beispiele.
- PermissionGate, Limits, Retry, Stuck-Detection, Persistenz, MCP und
  Sub-Agenten bleiben im Plain-Java-Host.

## Tests

`mvn verify` führt Unit- und Integrationstests aus und prüft das
JaCoCo-Line-Coverage-Gate (≥ 80 %, ohne Main-Klasse und Web-Handler).

## Dokumentation

- `docs/ADR.md` / `docs/ADR.en.md`
- `docs/ThreatModel.md` / `docs/ThreatModel.en.md`
- `docs/Evaluation.md` / `docs/Evaluation.en.md`

## API

Siehe `README.md` des Plain-Java-Projekts; die HTTP-Endpunkte sind identisch,
nur der Modell-Adapter unterscheidet sich.

