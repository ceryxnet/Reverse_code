#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ASSUME_YES=false
OUTPUT_ARGUMENT_SET=false
OUTPUT_REPOSITORY="${OUTPUT_REPOSITORY:-${ANALYSIS_OUTPUT:-"$ROOT_DIR/analysis-output"}}"
JDBC_IMAGE="${RESET_JDBC_JAVA_IMAGE:-maven:3.9.11-eclipse-temurin-25}"

usage() {
    cat <<'EOF'
Uso: ./reset-reverse-code-MacOS [OUTPUT_REPOSITORY] [--yes]

Reinizializza tutti i repository eliminando:
  - i file .jsonl presenti nella directory output;
  - tutti i nodi e le relazioni Neo4j;
  - tutte le righe delle tabelle applicative PostgreSQL tramite JDBC.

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

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "Questo script è destinato a macOS." >&2
    exit 1
fi

if ! command -v docker >/dev/null 2>&1 || ! docker info >/dev/null 2>&1; then
    echo "Docker Desktop non è disponibile o non è in esecuzione." >&2
    exit 1
fi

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
NEO4J_USER_VALUE="$(env_value NEO4J_USER neo4j)"
NEO4J_PASSWORD_VALUE="$(env_value NEO4J_PASSWORD change-me)"

if [[ ! "$POSTGRES_JDBC_URL_VALUE" =~ ^jdbc:postgresql://[^/[:space:]]+/[^[:space:]]+$ ]]; then
    echo "Configurare POSTGRES_JDBC_URL in .env con l'URL JDBC PostgreSQL." >&2
    exit 1
fi
if [[ -z "$POSTGRES_USER_VALUE" || -z "$POSTGRES_PASSWORD_VALUE" \
    || "$POSTGRES_PASSWORD_VALUE" == "change-me" ]]; then
    echo "Configurare POSTGRES_USER e POSTGRES_PASSWORD in .env." >&2
    exit 1
fi

jsonl_count="$(find "$OUTPUT_REPOSITORY" -type f -name '*.jsonl' -print | wc -l | tr -d ' ')"

cat <<EOF
Reset Reverse Code (macOS)
  JSONL:      $jsonl_count file in $OUTPUT_REPOSITORY
  PostgreSQL: connessione JDBC configurata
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

container_for() {
    local service="$1"
    docker ps \
        --all \
        --filter "label=com.docker.compose.project.working_dir=$ROOT_DIR" \
        --filter "label=com.docker.compose.service=$service" \
        --format '{{.ID}}' | head -1
}

backend_container="$(container_for backend)"
neo4j_container="$(container_for neo4j)"
if [[ -z "$backend_container" ]]; then
    echo "Container backend non trovato. Avviare prima lo stack Reverse Code." >&2
    exit 1
fi
if [[ -z "$neo4j_container" ]] || [[ "$(docker inspect -f '{{.State.Running}}' "$neo4j_container")" != true ]]; then
    echo "Container Neo4j non trovato o non in esecuzione per $ROOT_DIR." >&2
    exit 1
fi

backend_network="$(docker inspect -f '{{range $name, $_ := .NetworkSettings.Networks}}{{println $name}}{{end}}' "$backend_container" | head -1)"
if [[ -z "$backend_network" ]]; then
    echo "Impossibile determinare la rete Docker del backend." >&2
    exit 1
fi

if ! neo4j_cypher_shell="$(docker exec "$neo4j_container" sh -lc '
    command -v cypher-shell 2>/dev/null ||
    for path in /var/lib/neo4j/bin/cypher-shell /opt/neo4j/bin/cypher-shell; do
        if [ -x "$path" ]; then
            echo "$path"
            exit 0
        fi
    done
    exit 1
')"; then
    echo "cypher-shell non trovato nel container Neo4j." >&2
    exit 1
fi

TEMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/reverse-code-reset.XXXXXX")"
backend_was_running=false
cleanup() {
    if [[ "$backend_was_running" == true ]]; then
        if docker start "$backend_container" >/dev/null; then
            echo "Backend riavviato."
        else
            echo "Impossibile riavviare il backend." >&2
        fi
    fi
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

if ! docker cp "$backend_container:/app/app.jar" "$TEMP_DIR/backend.jar" >/dev/null; then
    echo "Impossibile recuperare il driver JDBC dall'immagine del backend." >&2
    exit 1
fi
postgres_driver_entry="$(unzip -Z1 "$TEMP_DIR/backend.jar" \
    | grep -E '^BOOT-INF/lib/postgresql-[^/]+\.jar$' | head -1)"
if [[ -z "$postgres_driver_entry" ]] \
    || ! unzip -p "$TEMP_DIR/backend.jar" "$postgres_driver_entry" > "$TEMP_DIR/postgresql.jar"; then
    echo "Driver PostgreSQL JDBC non trovato nell'applicazione backend." >&2
    exit 1
fi

cat > "$TEMP_DIR/ResetPostgres.java" <<'JAVA'
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class ResetPostgres {
    public static void main(String[] args) throws Exception {
        String url = required("POSTGRES_JDBC_URL");
        String user = required("POSTGRES_USER");
        String password = required("POSTGRES_PASSWORD");
        DriverManager.setLoginTimeout(15);
        Class.forName("org.postgresql.Driver");

        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            if (args.length == 1 && "check".equals(args[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.executeQuery("SELECT 1").close();
                }
                System.out.println("PostgreSQL: connessione JDBC verificata.");
                return;
            }
            if (args.length != 1 || !"reset".equals(args[0])) {
                throw new IllegalArgumentException("Modalità JDBC non valida.");
            }

            List<String> tables = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT tablename FROM pg_tables "
                            + "WHERE schemaname = 'public' "
                            + "AND tablename <> ? ORDER BY tablename")) {
                statement.setString(1, "flyway_schema_history");
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        tables.add(quoteIdentifier("public") + "."
                                + quoteIdentifier(result.getString(1)));
                    }
                }
            }

            if (!tables.isEmpty()) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("TRUNCATE TABLE " + String.join(", ", tables)
                            + " RESTART IDENTITY CASCADE");
                }
            }
            System.out.println("PostgreSQL: " + tables.size()
                    + " tabelle applicative svuotate tramite JDBC.");
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Variabile d'ambiente mancante: " + name);
        }
        return value;
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
JAVA

export POSTGRES_JDBC_URL="$POSTGRES_JDBC_URL_VALUE"
export POSTGRES_USER="$POSTGRES_USER_VALUE"
export POSTGRES_PASSWORD="$POSTGRES_PASSWORD_VALUE"
jdbc_command() {
    docker run --rm \
        --network "$backend_network" \
        --volume "$TEMP_DIR:/work" \
        --env POSTGRES_JDBC_URL \
        --env POSTGRES_USER \
        --env POSTGRES_PASSWORD \
        "$JDBC_IMAGE" \
        java --class-path /work/postgresql.jar /work/ResetPostgres.java "$1"
}

jdbc_command check

backend_running="$(docker inspect -f '{{.State.Running}}' "$backend_container")"
if [[ "$backend_running" == true ]]; then
    docker stop "$backend_container" >/dev/null
    backend_was_running=true
    echo "Backend arrestato per il reset."
fi

neo4j_deleted=0
while true; do
    neo4j_batch_output="$(docker exec \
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

jdbc_command reset

find "$OUTPUT_REPOSITORY" -type f -name '*.jsonl' -delete
echo "JSONL: $jsonl_count file eliminati."

if [[ "$backend_was_running" == true ]]; then
    docker start "$backend_container" >/dev/null
    backend_was_running=false
    echo "Backend riavviato."
fi
trap - EXIT
cleanup

echo "Reset completato."
