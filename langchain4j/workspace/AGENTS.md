# LangChain4j Workspace

This directory is the working directory of the LangChain4j harness.

- Put generated files here; use relative paths such as `HelloWorkspace.java`.
- This directory is configured through `AGENT_WORKSPACE` / `agent.workspace`.
- `HelloWorkspace.java` is the output of the short workspace demo.
- Prefer small, self-contained Java 21 programs without external dependencies.
- The harness may use `write_file`, `read_file`, `search_replace` and `bash`.
- `harness.db` and other runtime artifacts are created here.
