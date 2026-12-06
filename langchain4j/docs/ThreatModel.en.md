# Threat Model

[Deutsch](ThreatModel.md) | **English**

## Assets

- Source code and files in the working directory
- API keys and environment variables
- Session contents
- Cost budget of the LLM account

## Actors

- User (trusted but fallible)
- Model (not trusted for authorization)
- Repository contents (potentially manipulated)
- MCP server (depends on the trust tier)

## Main misuse cases

1. Prompt injection via read files or tool outputs
2. Destructive `bash` commands
3. Path traversal when reading or writing
4. Data exfiltration via network or MCP
5. Cost and resource explosion through endless loops

## Controls

- PermissionGate (PLAN/DEFAULT/YOLO): the model proposes, the host decides.
- Approvals are bound to `(toolName, canonicalArgsJson)` via SHA-256.
- Trust tiers for MCP; UNTRUSTED blocks write actions.
- Sub-agent allowlists and filtered tool schemas.
- Limits (turns, cost, wall clock) and stuck detection.
- Errors as observations instead of exception aborts.

## Residual risks

- Path traversal is not hard-blocked in the reference project.
- The workspace is an organization boundary, not a security sandbox: absolute
  paths remain possible.
- `bash` runs without a sandbox.
- SQLite is not encrypted.
- Audit events contain metadata only; sessions/snapshots still contain raw
  content and tool outputs and are not encrypted.

- Prompt injection can still lead to unwanted but approval-gated tool calls.
