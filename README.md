# Mein Java Coding Agent – drei Implementierungen

> **Online-Buch (Englisch):** [https://augmentia-de.github.io/java-agent-harness-book/en/index.html](https://augmentia-de.github.io/java-agent-harness-book/en/index.html)

**Deutsch** | [English](README.en.md)

Dieses Repository enthält die drei Varianten des im Buch beschriebenen
Agent-Harness. Jede Variante ist ein eigenständiges Maven-Projekt und folgt den
Coding-Agent-Prompts der jeweiligen Kapitel.

| Ordner | Kapitel | Host | LLM-Schicht | Start |
|---|---|---|---|---|
| `plain-java/` | 03–15 | JDK `HttpServer` | eigener `OpenAiModel`-Adapter | `mvn verify` / `mvn exec:java` |
| `langchain4j/` | 03A–15A | JDK `HttpServer` | LangChain4j `OpenAiChatModel` | `mvn verify` / `mvn exec:java` |
| `spring-ai/` | 03B–15B | Spring Boot MVC | Spring AI `ChatModel`/`ChatClient` | `mvn verify` / `mvn spring-boot:run` |

## Schnellstart

Die gemeinsamen Laufzeitwerte stehen in `.env`; sie ist auf **OpenRouter**
vorbereitet (Modell `baidu/ernie-5.5-flash-preview:free`). Setze den Key in der
Shell:

```bash
export OPENROUTER_API_KEY=sk-or-...
```

Ohne Key läuft das Harness mit `FakeModel`. `.env.example` ist die vollständige
Vorlage inklusive LLM-Block.

```bash
./start-plain-java.sh
./start-langchain4j.sh
./start-spring-ai.sh
```

Die Skripte laden `.env`, exportieren alle Variablen und starten die jeweilige
Variante. Mit `ENV_FILE=/pfad/zu/env ./start-...sh` kann eine andere Datei
verwendet werden.

Alternativ direkt in den Projekten:

```bash
cd plain-java && mvn verify
cd ../langchain4j && mvn verify
cd ../spring-ai && mvn verify
```

Danach jeweils starten:

```bash
# plain-java oder langchain4j
mvn exec:java -Dexec.mainClass=de.augmentia.harness.HarnessApplication

# spring-ai
mvn spring-boot:run
```

Die Anwendung läuft unter <http://localhost:18000>. Ohne API-Key wird das
deterministische `FakeModel` verwendet. Für ein echtes OpenAI-kompatibles Modell
den LLM-Block aus `.env.example` in `.env` übernehmen:

```bash
LLM_PROVIDER=openai
OPENAI_API_KEY=sk-...
OPENAI_MODEL=gpt-4o-mini
OPENAI_BASE_URL=https://api.openai.com/v1
```

## Workspace

Jede Variante hat einen eigenen Arbeitsbereich:

- `plain-java/workspace/`
- `langchain4j/workspace/`
- `spring-ai/workspace/`

Der Workspace ist über `AGENT_WORKSPACE` (Env) bzw. `agent.workspace`
(`application.properties`) konfigurierbar. Die Startskripte lösen den Wert auf
und exportieren den absoluten Pfad; direkte Maven-Starts verwenden
`agent.workspace=workspace` aus der jeweiligen `application.properties`.
Relative Pfade der Tools, das Arbeitsverzeichnis von `bash` und die
SQLite-Session (`harness.db`) beziehen sich auf diesen Workspace. Ein anderer
Workspace kann z. B. so gesetzt werden:

```bash
AGENT_WORKSPACE=/tmp/agent-workspace ./start-plain-java.sh
```

In jedem Workspace liegt bereits ein kleines, vom Harness erzeugtes
`HelloWorkspace.java`:

| Workspace | Ausgabe |
|---|---|
| `plain-java/workspace/` | `Hello from the plain-java workspace` |
| `langchain4j/workspace/` | `Hello from the LangChain4j workspace` |
| `spring-ai/workspace/` | `Hello from the Spring AI workspace` |

Die Demo wurde mit dem lokalen Ollama-Modell `granite4.2:3b` und einem kurzen
Prompt ausgeführt. Der Prompt hatte die Form:

```text
Use write_file to create a file named HelloWorkspace.java.
The public class must be named HelloWorkspace.
It must print "Hello from the <variant> workspace".
Do not add a package. Use the relative path HelloWorkspace.java.
```

Reproduzierbar ist das über `demo-ollama.env`:

```bash
ENV_FILE=demo-ollama.env ./start-plain-java.sh
# Prompt im Chat eingeben; danach:
cd plain-java/workspace && javac HelloWorkspace.java && java HelloWorkspace
```

Die Demo-Env setzt `AGENT_PERMISSION_MODE=YOLO`, damit der Agent die Datei
schreiben darf. Für normale Läufe bleibt `DEFAULT` aktiv.

Analog für `start-langchain4j.sh` und `start-spring-ai.sh`.

**Hinweis zu OpenAI-kompatiblen Endpoints:** `OPENAI_BASE_URL` enthält bei
Plain Java und LangChain4j den Pfad `/v1`. Spring AI verwendet dagegen
`SPRING_AI_OPENAI_BASE_URL` ohne `/v1` und
`SPRING_AI_OPENAI_CHAT_OPTIONS_MODEL` für den Modellnamen. Beide Variablen
stehen in `demo-ollama.env` als Beispiel.

## Buchsprachen

Das Buch selbst liegt zweisprachig vor:

- Deutsch: [de/index.html](de/index.html)
- Englisch: [en/index.html](en/index.html) – **Standard**

Die englische Ausgabe wird standardmäßig geladen; die deutsche Ausgabe bleibt
unter `de/` erreichbar. Beide Sprachbäume enthalten `book/` (Kapitel) und
`Beispiele/`. Die englische Ausgabe ist eine maschinell unterstützte
Übersetzung; Code-Blöcke bleiben unverändert, technische Bezeichner werden
beibehalten.

## Gemeinsamer Funktionsumfang

- Agent-Loop mit Tool-Calling: `bash`, `read_file`, `write_file`, `search_replace`
- Kontext-Discovery über `AGENTS.md`, `CLAUDE.md`, `CONTEXT.md`, `.cursorrules`, `GEMINI.md`
- Retry mit exponentiellem Backoff und typisierten Fehlern
- Limits (Turns, Kosten, Wanduhr), Token-Schätzung und Compaction
- Stuck-Detection und Malformed-Handling
- PermissionGate mit `PLAN`, `DEFAULT`, `YOLO`, Approval-Dialog und TOCTOU-Schutz
- SSE-Streaming, SQLite-Sessions, Snapshots und Revert
- MCP-Client (JSON-RPC, Trust-Tiers) und Sub-Agenten mit Allowlist
- Web-UI mit Chatfenster und Property Panel

## Logging, DB und Tracing

- SQLite: `workspace/harness.db` mit `sessions`, `snapshots` und `events`
- ASK-Freigaben warten standardmäßig 60 s (`agent.approval-timeout-ms` / `AGENT_APPROVAL_TIMEOUT`); danach fail-closed
- Datei-Logs: `logs/harness.log`, Rotation bei 1 MB, maximal 10 Archive, Gesamtcap 10 MB
- Log-Verzeichnis über `LOG_DIR`; die Startskripte nutzen `<projekt>/logs`
- `events` enthält nur Metadaten: `trace_id`, `span_id`, `session_id`, `turn`,
  `event_type`, `tool_name`, `duration_ms`, `status`, `error_class`, `created_at`
- Keine Prompts, Tool-Argumente oder Tool-Ausgaben in `events`
- Eine `trace_id` pro Lauf, eine `span_id` pro Operation
- Audit-Abfrage: `GET /api/events?limit=50`
- Session-Löschen entfernt Snapshots und Events
- Die UI zeigt Session-/Trace-ID und die letzten Events
- Ein externer Tracing-Exporter (OpenTelemetry/Micrometer) ist nicht konfiguriert

## Versionsstand

- Java 21
- Plain Java: Jackson `2.23.0`, SQLite JDBC `3.54.1.0`, SLF4J `2.0.20`,
  JUnit `5.14.5`, JaCoCo `0.8.16`
- LangChain4j: BOM `1.24.1` (Java-17-Bytecode, Java 21 kompatibel)
- Spring AI: Spring Boot `3.5.16`, Spring AI BOM `1.1.8`

## Tests und Coverage

Jedes Projekt führt `mvn verify` mit Unit- und Integrationstests sowie einem
JaCoCo-Line-Coverage-Gate (≥ 80 %) aus. Die Main-Klasse und die jeweilige
Web-/Controller-Schicht sind vom Gate ausgenommen, weil sie über die
Integrationstests abgedeckt werden.

## Dokumentation

Die englische Gesamtübersicht liegt in `README.en.md`; die Projekt-READMEs
haben jeweils eine `README.en.md`-Variante. Jedes Projekt enthält
`docs/ADR.md`, `docs/ThreatModel.md` und `docs/Evaluation.md` sowie die
englischen Pendants `*.en.md`.
