#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env}"
if [[ "$ENV_FILE" != /* ]]; then
    ENV_FILE="$ROOT_DIR/$ENV_FILE"
fi

if ! command -v mvn >/dev/null 2>&1; then
    echo "Error: mvn not found in PATH." >&2
    exit 1
fi

if [[ ! -f "$ENV_FILE" ]]; then
    echo "Missing $ENV_FILE; creating it from .env.example."
    cp "$ROOT_DIR/.env.example" "$ENV_FILE"
fi

# Load the env file without overriding variables that are already set.
while IFS= read -r line || [[ -n "$line" ]]; do
    [[ -z "$line" || "$line" == \#* ]] && continue
    key="${line%%=*}"
    key="${key//[[:space:]]/}"
    value="${line#*=}"
    if [[ "$value" == \"*\" && "$value" == *\" ]]; then
        value="${value:1:${#value}-2}"
    elif [[ "$value" == \'*\' && "$value" == *\' ]]; then
        value="${value:1:${#value}-2}"
    fi
    # Expand ${VAR} references from the current environment.
    while [[ "$value" =~ \$\{([A-Za-z_][A-Za-z0-9_]*)\} ]]; do
        var="${BASH_REMATCH[1]}"
        value="${value//\$\{$var\}/${!var:-}}"
    done
    if [[ -z "${!key:-}" ]]; then
        export "$key=$value"
    fi
done < "$ENV_FILE"

# Keep the OpenRouter and OpenAI key variables in sync for all adapters.
if [[ -z "${OPENAI_API_KEY:-}" && -n "${OPENROUTER_API_KEY:-}" ]]; then
    export OPENAI_API_KEY="$OPENROUTER_API_KEY"
fi
if [[ -z "${OPENROUTER_API_KEY:-}" && -n "${OPENAI_API_KEY:-}" ]]; then
    export OPENROUTER_API_KEY="$OPENAI_API_KEY"
fi

WORKSPACE="${AGENT_WORKSPACE:-workspace}"
if [[ "$WORKSPACE" != /* ]]; then
    WORKSPACE="$ROOT_DIR/spring-ai/$WORKSPACE"
fi
mkdir -p "$WORKSPACE"
export AGENT_WORKSPACE="$WORKSPACE"

LOG_DIR="${LOG_DIR:-logs}"
if [[ "$LOG_DIR" != /* ]]; then
    LOG_DIR="$ROOT_DIR/spring-ai/$LOG_DIR"
fi
mkdir -p "$LOG_DIR"
export LOG_DIR

echo "Starting Spring AI harness with $ENV_FILE"
echo "Workspace: $WORKSPACE"
cd "$WORKSPACE"
exec mvn -q -f "$ROOT_DIR/spring-ai/pom.xml" spring-boot:run \
    -Dspring-boot.run.workingDirectory="$WORKSPACE" "$@"
