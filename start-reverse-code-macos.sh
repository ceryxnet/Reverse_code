#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOURCE_REPOSITORY="${1:-${SOURCE_REPOSITORY:-}}"
ANALYSIS_OUTPUT="${ANALYSIS_OUTPUT:-"$ROOT_DIR/analysis-output"}"

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "Questo script è destinato a macOS." >&2
    exit 1
fi

if ! command -v docker >/dev/null 2>&1; then
    echo "Docker Desktop non è installato. Installarlo e avviarlo prima di continuare." >&2
    exit 1
fi
if ! docker compose version >/dev/null 2>&1; then
    echo "Docker Compose v2 non è disponibile. Aggiornare Docker Desktop." >&2
    exit 1
fi
if ! command -v curl >/dev/null 2>&1; then
    echo "curl non è disponibile." >&2
    exit 1
fi
if ! docker info >/dev/null 2>&1; then
    echo "Docker Desktop non è in esecuzione. Avviarlo e riprovare." >&2
    exit 1
fi

if [[ -z "$SOURCE_REPOSITORY" ]]; then
    echo "Uso: bash ./start-reverse-code-macos.sh /percorso/assoluto/repository-da-analizzare" >&2
    echo "In alternativa impostare SOURCE_REPOSITORY." >&2
    exit 1
fi
if [[ ! -d "$SOURCE_REPOSITORY" ]]; then
    echo "La directory sorgente non esiste: $SOURCE_REPOSITORY" >&2
    exit 1
fi

SOURCE_REPOSITORY="$(cd "$SOURCE_REPOSITORY" && pwd)"
mkdir -p "$ANALYSIS_OUTPUT"
ANALYSIS_OUTPUT="$(cd "$ANALYSIS_OUTPUT" && pwd)"

if [[ ! -f "$ROOT_DIR/.env" ]]; then
    cp "$ROOT_DIR/.env.example" "$ROOT_DIR/.env"
    echo "Creato .env da .env.example. Verificare le password prima di continuare."
fi

env_value() {
    local key="$1"
    local default="$2"
    local value
    value="$(sed -n "s/^${key}=//p" "$ROOT_DIR/.env" | tail -1)"
    value="${value:-$default}"
    case "$value" in
        \"*\") value="${value:1:${#value}-2}" ;;
        \'*\') value="${value:1:${#value}-2}" ;;
    esac
    printf '%s' "$value"
}

POSTGRES_JDBC_URL_VALUE="$(env_value POSTGRES_JDBC_URL '')"
POSTGRES_USER_VALUE="$(env_value POSTGRES_USER '')"
POSTGRES_PASSWORD_VALUE="$(env_value POSTGRES_PASSWORD '')"
if [[ ! "$POSTGRES_JDBC_URL_VALUE" =~ ^jdbc:postgresql://[^/[:space:]]+/[^[:space:]]+$ ]]; then
    echo "Configurare POSTGRES_JDBC_URL in .env con l'URL JDBC del database remoto." >&2
    exit 1
fi
if [[ -z "$POSTGRES_USER_VALUE" || -z "$POSTGRES_PASSWORD_VALUE" \
    || "$POSTGRES_PASSWORD_VALUE" == "change-me" ]]; then
    echo "Configurare POSTGRES_USER e POSTGRES_PASSWORD in .env." >&2
    exit 1
fi

cd "$ROOT_DIR"
COMPOSE=(
    docker compose
    -f docker-compose.yml
    -f compose.analysis.override.yml
)

run_compose() {
    SOURCE_REPOSITORY="$SOURCE_REPOSITORY" \
        ANALYSIS_OUTPUT="$ANALYSIS_OUTPUT" \
        "${COMPOSE[@]}" "$@"
}

run_compose down --remove-orphans
run_compose up -d --build

echo "Attesa disponibilità dell'API..."
for _ in {1..60}; do
    if curl -fsS http://localhost:8081/api/system/status >/dev/null 2>&1; then
        echo "Reverse Code avviato:"
        echo "  Frontend: http://localhost:5173"
        echo "  Backend:  http://localhost:8081"
        echo "  Neo4j:    http://localhost:7474"
        echo "  PostgreSQL: database remoto configurato"
        echo "  Sorgenti: $SOURCE_REPOSITORY -> /input/legacy-app"
        echo "  Output:   $ANALYSIS_OUTPUT"
        exit 0
    fi
    sleep 3
done

echo "L'API non è diventata disponibile entro 3 minuti." >&2
run_compose logs --tail=150 backend >&2
exit 1
