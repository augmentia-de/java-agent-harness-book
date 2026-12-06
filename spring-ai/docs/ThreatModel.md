# Threat Model

**Deutsch** | [English](ThreatModel.en.md)

## Assets

- Quellcode und Dateien im Arbeitsverzeichnis
- API-Keys und Umgebungsvariablen
- Session-Inhalte
- Kostenbudget des LLM-Kontos

## Akteure

- Benutzer (vertrauenswürdig, aber fehleranfällig)
- Modell (nicht vertrauenswürdig für Autorisierung)
- Repository-Inhalte (potenziell manipuliert)
- MCP-Server (abhängig vom Trust-Tier)

## Zentrale Missbrauchsfälle

1. Prompt Injection über gelesene Dateien oder Tool-Outputs
2. Destruktive `bash`-Befehle
3. Pfad-Traversal beim Lesen oder Schreiben
4. Datenexfiltration über Netzwerk oder MCP
5. Kosten- und Ressourcen-Explosion durch Endlosschleifen

## Kontrollen

- PermissionGate (PLAN/DEFAULT/YOLO): Das Modell schlägt vor, der Host entscheidet.
- Freigaben sind an `(toolName, canonicalArgsJson)` per SHA-256 gebunden.
- Trust-Tiers für MCP; UNTRUSTED blockiert Schreibaktionen.
- Sub-Agent-Allowlists und gefilterte Tool-Schemas.
- Limits (Turns, Kosten, Wanduhr) und Stuck-Detection.
- Fehler als Beobachtung statt Exception-Abbruch.

## Restrisiken

- Pfad-Traversal ist im Referenzprojekt nicht hart geblockt.
- Der Workspace ist eine Ordnungsgrenze, keine Sicherheits-Sandbox: absolute
  Pfade bleiben möglich.
- `bash` läuft ohne Sandbox.
- SQLite ist nicht verschlüsselt.
- Audit-Events enthalten nur Metadaten; Sessions/Snapshots enthalten weiterhin
  Rohinhalte und Tool-Ausgaben und sind nicht verschlüsselt.

- Prompt Injection kann weiterhin zu unerwünschten, aber freigabepflichtigen
  Tool-Aufrufen führen.
