#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ASSUME_YES=false
OUTPUT_ARGUMENT_SET=false
OUTPUT_REPOSITORY="${OUTPUT_REPOSITORY:-${ANALYSIS_OUTPUT:-"$ROOT_DIR/analysis-output"}}"

usage() {
    cat <<'EOF'
Uso: ./reset-reverse-code.sh [OUTPUT_REPOSITORY] [--yes]

Reinizializza tutti i repository eliminando:
  - i file .jsonl presenti nella directory output;
  - tutti i nodi e le relazioni Neo4j;
  - tutte le righe delle tabelle applicative PostgreSQL.

Schema Flyway, vincoli, indici ed estensioni PostgreSQL/Neo4j vengono conservati.
Le directory e i repository sorgente non vengono eliminati.
EOF
}

while (($#)); do
    case "$1" in
        -y|--yes)
            ASSUME_YES=true
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        --)
            shift
            if (($# > 1)); then
                echo "Troppi argomenti." >&2
                usage >&2
                exit 2
            fi
            [[ $# -eq 1 ]] && OUTPUT_REPOSITORY="$1"
            break
            ;;
        -*)
            echo "Opzione non riconosciuta: $1" >&2
            usage >&2
            exit 2
            ;;
        *)
            if [[ "$OUTPUT_ARGUMENT_SET" == true ]]; then
                echo "È consentita una sola directory output." >&2
                usage >&2
                exit 2
            fi
            OUTPUT_REPOSITORY="$1"
            OUTPUT_ARGUMENT_SET=true
            ;;
    esac
    shift
done

if ! mkdir -p "$OUTPUT_REPOSITORY"; then
    echo "Impossibile creare o accedere alla directory output: $OUTPUT_REPOSITORY" >&2
    exit 1
fi
OUTPUT_REPOSITORY="$(cd "$OUTPUT_REPOSITORY" && pwd)"

if [[ "$OUTPUT_REPOSITORY" == "/" || "$OUTPUT_REPOSITORY" == "$ROOT_DIR" ]]; then
    echo "Directory output non sicura: $OUTPUT_REPOSITORY" >&2
    exit 2
fi

env_value() {
    local key="$1"
    local default="$2"
    local value
    value="$(sed -n "s/^${key}=//p" "$ROOT_DIR/.env" 2>/dev/null | tail -1)"
    printf '%s' "${value:-$default}"
}

POSTGRES_HOST_VALUE="$(env_value POSTGRES_HOST localhost)"
POSTGRES_PORT_VALUE="$(env_value POSTGRES_PORT 5432)"
POSTGRES_DB_VALUE="$(env_value POSTGRES_DB legacy_discovery)"
POSTGRES_USER_VALUE="$(env_value POSTGRES_USER legacy)"
POSTGRES_PASSWORD_VALUE="$(env_value POSTGRES_PASSWORD change-me)"
NEO4J_USER_VALUE="$(env_value NEO4J_USER neo4j)"
NEO4J_PASSWORD_VALUE="$(env_value NEO4J_PASSWORD change-me)"

case "$POSTGRES_HOST_VALUE" in
    host.docker.internal|postgres)
        POSTGRES_HOST_VALUE="localhost"
        ;;
esac

jsonl_count="$(find "$OUTPUT_REPOSITORY" -type f -name '*.jsonl' -print | wc -l)"

cat <<EOF
Reset Reverse Code
  JSONL:      $jsonl_count file in $OUTPUT_REPOSITORY
  PostgreSQL: $POSTGRES_DB_VALUE@$POSTGRES_HOST_VALUE:$POSTGRES_PORT_VALUE
  Neo4j:      tutti i nodi e le relazioni

L'operazione non elimina repository sorgente, schema Flyway, indici o vincoli.
EOF

if [[ "$ASSUME_YES" != true ]]; then
    read -r -p 'Confermare il reset completo [yes/NO]: ' confirmation
    if [[ "$confirmation" != "yes" ]]; then
        echo "Reset annullato."
        exit 0
    fi
fi

DOCKER=(docker)
if ! docker info >/dev/null 2>&1; then
    if command -v sudo >/dev/null 2>&1; then
        DOCKER=(sudo docker)
    else
        echo "Docker non è accessibile." >&2
        exit 1
    fi
fi

container_for() {
    local service="$1"
    "${DOCKER[@]}" ps \
        --filter "label=com.docker.compose.project.working_dir=$ROOT_DIR" \
        --filter "label=com.docker.compose.service=$service" \
        --format '{{.ID}}' | head -1
}

backend_container="$(container_for backend)"
neo4j_container="$(container_for neo4j)"
backend_was_running=false

restart_backend() {
    if [[ "$backend_was_running" == true && -n "$backend_container" ]]; then
        "${DOCKER[@]}" start "$backend_container" >/dev/null
        echo "Backend riavviato."
    fi
}
trap restart_backend EXIT

if [[ -z "$neo4j_container" ]]; then
    echo "Container Neo4j non trovato per $ROOT_DIR." >&2
    exit 1
fi

if ! neo4j_cypher_shell="$("${DOCKER[@]}" exec "$neo4j_container" sh -lc '
    command -v cypher-shell 2>/dev/null ||
    for path in /var/lib/neo4j/bin/cypher-shell /opt/neo4j/bin/cypher-shell; do
        if [ -x "$path" ]; then
            echo "$path"
            exit 0
        fi
    done
    exit 1
')" || [[ -z "$neo4j_cypher_shell" ]]; then
    echo "cypher-shell non trovato nel container Neo4j." >&2
    exit 1
fi

PGPASSWORD="$POSTGRES_PASSWORD_VALUE" psql \
    -X -v ON_ERROR_STOP=1 -q \
    -h "$POSTGRES_HOST_VALUE" \
    -p "$POSTGRES_PORT_VALUE" \
    -U "$POSTGRES_USER_VALUE" \
    -d "$POSTGRES_DB_VALUE" \
    -c 'SELECT 1' >/dev/null

if [[ -n "$backend_container" ]]; then
    "${DOCKER[@]}" stop "$backend_container" >/dev/null
    backend_was_running=true
    echo "Backend arrestato per il reset."
fi

neo4j_deleted=0
while true; do
    neo4j_batch_output="$("${DOCKER[@]}" exec \
        "$neo4j_container" \
        "$neo4j_cypher_shell" \
        --format plain \
        -u "$NEO4J_USER_VALUE" \
        -p "$NEO4J_PASSWORD_VALUE" \
        'MATCH (n) WITH n LIMIT 500 DETACH DELETE n RETURN count(*) AS deleted;')"
    neo4j_batch_deleted="$(printf '%s\n' "$neo4j_batch_output" \
        | tail -1 | tr -cd '0-9')"
    if [[ -z "$neo4j_batch_deleted" ]]; then
        echo "Neo4j: risposta batch non valida." >&2
        printf '%s\n' "$neo4j_batch_output" >&2
        exit 1
    fi
    if [[ "$neo4j_batch_deleted" -eq 0 ]]; then
        break
    fi
    neo4j_deleted=$((neo4j_deleted + neo4j_batch_deleted))
    printf 'Neo4j: %d nodi eliminati...\r' "$neo4j_deleted"
done
printf '\nNeo4j: %d nodi e relative relazioni eliminati.\n' "$neo4j_deleted"

PGPASSWORD="$POSTGRES_PASSWORD_VALUE" psql \
    -X \
    -v ON_ERROR_STOP=1 \
    -h "$POSTGRES_HOST_VALUE" \
    -p "$POSTGRES_PORT_VALUE" \
    -U "$POSTGRES_USER_VALUE" \
    -d "$POSTGRES_DB_VALUE" <<'SQL'
DO $$
DECLARE
    tables_to_clear text;
BEGIN
    SELECT string_agg(format('%I.%I', schemaname, tablename), ', ' ORDER BY tablename)
      INTO tables_to_clear
      FROM pg_tables
     WHERE schemaname = 'public'
       AND tablename <> 'flyway_schema_history';

    IF tables_to_clear IS NOT NULL THEN
        EXECUTE 'TRUNCATE TABLE ' || tables_to_clear || ' RESTART IDENTITY CASCADE';
    END IF;
END
$$;
SQL
echo "PostgreSQL: tabelle applicative svuotate."

find "$OUTPUT_REPOSITORY" -type f -name '*.jsonl' -delete
echo "JSONL: $jsonl_count file eliminati."

restart_backend
backend_was_running=false
trap - EXIT

echo "Reset completato."
