#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOURCE_REPOSITORY="${1:-${SOURCE_REPOSITORY:-}}"
OUTPUT_REPOSITORY="${2:-${OUTPUT_REPOSITORY:-${ANALYSIS_OUTPUT:-"$ROOT_DIR/analysis-output"}}}"
# Backward-compatible alias used by older local configurations.
ANALYSIS_OUTPUT="$OUTPUT_REPOSITORY"

if [[ "$(uname -s)" != "Linux" ]]; then
    echo "Questo script supporta Linux. Su Windows usare start-reverse-code.ps1." >&2
    exit 1
fi

run_as_root() {
    if [[ "$(id -u)" -eq 0 ]]; then
        "$@"
    elif command -v sudo >/dev/null 2>&1; then
        sudo "$@"
    else
        echo "Servono privilegi amministrativi per installare Docker, Node.js e PostgreSQL." >&2
        exit 1
    fi
}

run_as_postgres() {
    if [[ "$(id -u)" -eq 0 ]]; then
        runuser -u postgres -- "$@"
    elif command -v sudo >/dev/null 2>&1; then
        sudo -u postgres "$@"
    else
        echo "Servono privilegi amministrativi per configurare PostgreSQL locale." >&2
        exit 1
    fi
}

install_packages() {
    local packages=()
    if command -v apt-get >/dev/null 2>&1; then
        local postgres_version

        run_as_root apt-get update

        if ! command -v docker >/dev/null 2>&1; then
            if dpkg-query -W -f='${db:Status-Status}' containerd.io 2>/dev/null | grep -qx installed; then
                packages+=(docker-ce)
            else
                packages+=(docker.io)
            fi
        fi
        command -v node >/dev/null 2>&1 || packages+=(nodejs)
        command -v npm >/dev/null 2>&1 || packages+=(npm)
        command -v psql >/dev/null 2>&1 || packages+=(postgresql postgresql-client)
        command -v curl >/dev/null 2>&1 || packages+=(curl)
        if ((${#packages[@]})); then
            run_as_root apt-get install -y "${packages[@]}"
        fi

        if ! docker compose version >/dev/null 2>&1 \
            && ! command -v docker-compose >/dev/null 2>&1; then
            if ! run_as_root apt-get install -y --no-install-recommends docker-compose-plugin; then
                echo "docker-compose-plugin non disponibile; provo docker-compose-v2." >&2
                if ! run_as_root apt-get install -y --no-install-recommends docker-compose-v2; then
                    echo "docker-compose-v2 non disponibile; provo docker-compose." >&2
                    run_as_root apt-get install -y --no-install-recommends docker-compose
                fi
            fi
        fi

        if ! postgres_sharedir >/dev/null; then
            postgres_version="$(postgres_major_version)"
            run_as_root apt-get install -y "postgresql-${postgres_version}-pgvector"
        fi
    elif command -v dnf >/dev/null 2>&1; then
        command -v docker >/dev/null 2>&1 || packages+=(moby-engine)
        run_as_root dnf install -y "${packages[@]}" nodejs npm postgresql-server postgresql pgvector curl
        if ! docker compose version >/dev/null 2>&1 \
            && ! command -v docker-compose >/dev/null 2>&1; then
            if ! run_as_root dnf install -y docker-compose; then
                run_as_root dnf install -y docker-compose-plugin
            fi
        fi
        run_as_root postgresql-setup --initdb 2>/dev/null || true
    elif command -v yum >/dev/null 2>&1; then
        command -v docker >/dev/null 2>&1 || packages+=(moby-engine)
        run_as_root yum install -y "${packages[@]}" nodejs npm postgresql-server postgresql pgvector curl
        if ! docker compose version >/dev/null 2>&1 \
            && ! command -v docker-compose >/dev/null 2>&1; then
            if ! run_as_root yum install -y docker-compose; then
                run_as_root yum install -y docker-compose-plugin
            fi
        fi
        run_as_root postgresql-setup initdb 2>/dev/null || true
    elif command -v zypper >/dev/null 2>&1; then
        command -v docker >/dev/null 2>&1 || packages+=(docker)
        if ! docker compose version >/dev/null 2>&1 \
            && ! command -v docker-compose >/dev/null 2>&1; then
            packages+=(docker-compose)
        fi
        run_as_root zypper --non-interactive install "${packages[@]}" nodejs npm postgresql postgresql-server curl
        run_as_root zypper --non-interactive install pgvector
    elif command -v apk >/dev/null 2>&1; then
        command -v docker >/dev/null 2>&1 || packages+=(docker)
        if ! docker compose version >/dev/null 2>&1 \
            && ! command -v docker-compose >/dev/null 2>&1; then
            packages+=(docker-cli-compose)
        fi
        run_as_root apk add "${packages[@]}" nodejs npm postgresql postgresql-client curl
        run_as_root apk add pgvector
    else
        echo "Gestore pacchetti non supportato. Installare Docker, Node.js e PostgreSQL manualmente." >&2
        exit 1
    fi
}

postgres_major_version() {
    local version
    if command -v pg_isready >/dev/null 2>&1 \
        && pg_isready -h localhost -p 5432 >/dev/null 2>&1; then
        if ! version="$(run_as_postgres psql -Atqc 'SHOW server_version_num')"; then
            echo "Impossibile leggere la versione del server PostgreSQL attivo." >&2
            return 1
        fi
        if [[ "$version" =~ ^[0-9]+$ ]]; then
            printf '%s\n' "$((version / 10000))"
            return
        fi
    elif command -v pg_config >/dev/null 2>&1; then
        version="$(pg_config --version)"
        if [[ "$version" =~ PostgreSQL[[:space:]]+([0-9]+) ]]; then
            printf '%s\n' "${BASH_REMATCH[1]}"
            return
        fi
    elif command -v psql >/dev/null 2>&1; then
        version="$(psql --version)"
        if [[ "$version" =~ [[:space:]]([0-9]+)\. ]]; then
            printf '%s\n' "${BASH_REMATCH[1]}"
            return
        fi
    fi
    echo "Impossibile determinare la versione principale di PostgreSQL per installare pgvector." >&2
    return 1
}

env_value() {
    local key="$1"
    local default="$2"
    local value
    value="$(sed -n "s/^${key}=//p" "$ROOT_DIR/.env" 2>/dev/null | tail -1)"
    printf '%s' "${value:-$default}"
}

postgres_sharedir() {
    local candidate
    local version
    if command -v apt-get >/dev/null 2>&1 \
        && command -v pg_isready >/dev/null 2>&1 \
        && pg_isready -h localhost -p 5432 >/dev/null 2>&1; then
        version="$(postgres_major_version)" || return 1
        candidate="/usr/share/postgresql/$version"
        if [[ -f "$candidate/extension/vector.control" ]]; then
            printf '%s\n' "$candidate"
            return
        fi
        return 1
    fi
    if command -v pg_config >/dev/null 2>&1; then
        candidate="$(pg_config --sharedir)"
        if [[ -f "$candidate/extension/vector.control" ]]; then
            printf '%s\n' "$candidate"
            return
        fi
        return 1
    fi
    for candidate in \
        /usr/share/pgsql \
        /usr/share/postgresql/* \
        /usr/local/pgsql/share; do
        if [[ -f "$candidate/extension/vector.control" ]]; then
            printf '%s\n' "$candidate"
            return
        fi
    done
    return 1
}

configure_local_postgres() {
    local db_name="$1"
    local db_user="$2"
    local db_password="$3"
    local postgres_config
    local postgres_hba

    if command -v systemctl >/dev/null 2>&1; then
        run_as_root systemctl enable --now postgresql
    fi

    if ! pg_isready -h localhost -p 5432 >/dev/null 2>&1; then
        echo "PostgreSQL non è raggiungibile sulla porta locale 5432." >&2
        exit 1
    fi
    if ! postgres_sharedir >/dev/null; then
        echo "PostgreSQL è installato ma manca l'estensione pgvector." >&2
        exit 1
    fi

    postgres_config="$(run_as_postgres psql -Atc 'SHOW config_file')"
    postgres_hba="$(run_as_postgres psql -Atc 'SHOW hba_file')"

    if ! run_as_root grep -qF "listen_addresses = '*'" "$postgres_config"; then
        printf "\n# Managed by Reverse Code\nlisten_addresses = '*'\n" \
            | run_as_root tee -a "$postgres_config" >/dev/null
    fi
    run_as_root sed -i '/# reverse_code_docker/d' "$postgres_hba"
    printf '\n# Managed by Reverse Code; private container networks only\n' \
        | run_as_root tee -a "$postgres_hba" >/dev/null
    printf '%s\n' \
        'host    all    all    172.16.0.0/12    scram-sha-256    # reverse_code_docker' \
        | run_as_root tee -a "$postgres_hba" >/dev/null

    run_as_postgres psql \
        -v ON_ERROR_STOP=1 \
        -v db_name="$db_name" \
        -v db_user="$db_user" \
        -v db_password="$db_password" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'db_user', :'db_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'db_user')\gexec
SELECT format('ALTER ROLE %I WITH LOGIN PASSWORD %L', :'db_user', :'db_password')\gexec
SELECT format('CREATE DATABASE %I OWNER %I', :'db_name', :'db_user')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'db_name')\gexec
SQL

    run_as_postgres psql \
        -v ON_ERROR_STOP=1 \
        -d "$db_name" \
        -c 'CREATE EXTENSION IF NOT EXISTS vector;' >/dev/null

    if command -v systemctl >/dev/null 2>&1; then
        run_as_root systemctl restart postgresql
    else
        run_as_postgres psql -c 'SELECT pg_reload_conf()' >/dev/null
    fi

    if command -v firewall-cmd >/dev/null 2>&1 \
        && run_as_root firewall-cmd --state >/dev/null 2>&1; then
        run_as_root firewall-cmd --permanent \
            --add-rich-rule='rule family=ipv4 source address=172.16.0.0/12 port port=5432 protocol=tcp accept' \
            >/dev/null
        run_as_root firewall-cmd --reload >/dev/null
    fi
}

missing=()
command -v docker >/dev/null 2>&1 || missing+=("Docker")
command -v node >/dev/null 2>&1 || missing+=("Node.js")
command -v npm >/dev/null 2>&1 || missing+=("npm")
command -v psql >/dev/null 2>&1 || missing+=("PostgreSQL")
command -v curl >/dev/null 2>&1 || missing+=("curl")
if ! postgres_sharedir >/dev/null; then
    missing+=("PostgreSQL pgvector")
fi
if ! docker compose version >/dev/null 2>&1 \
    && ! command -v docker-compose >/dev/null 2>&1; then
    missing+=("Docker Compose")
fi

if ((${#missing[@]})); then
    echo "Componenti mancanti: ${missing[*]}"
    install_packages
fi

if command -v systemctl >/dev/null 2>&1; then
    run_as_root systemctl enable --now docker >/dev/null 2>&1 || true
fi

DOCKER=(docker)
if ! docker info >/dev/null 2>&1; then
    if command -v sudo >/dev/null 2>&1 && sudo docker info >/dev/null 2>&1; then
        DOCKER=(sudo docker)
    else
        echo "Il demone Docker non è accessibile. Verificare che il servizio docker sia avviato." >&2
        exit 1
    fi
fi

if "${DOCKER[@]}" compose version >/dev/null 2>&1; then
    COMPOSE=("${DOCKER[@]}" compose)
elif command -v docker-compose >/dev/null 2>&1; then
    COMPOSE=()
    if [[ "$(id -u)" -eq 0 ]]; then
        COMPOSE=(docker-compose)
    else
        COMPOSE=(sudo docker-compose)
    fi
else
    echo "Docker Compose non è disponibile. Installare docker-compose oppure docker-compose-plugin." >&2
    exit 1
fi

if [[ -z "$SOURCE_REPOSITORY" ]]; then
    echo "Uso: ./start-reverse-code.sh SOURCE_REPOSITORY [OUTPUT_REPOSITORY]" >&2
    echo "In alternativa impostare SOURCE_REPOSITORY e, opzionalmente, OUTPUT_REPOSITORY." >&2
    exit 1
fi

SOURCE_REPOSITORY="$(cd "$SOURCE_REPOSITORY" && pwd)"
mkdir -p "$OUTPUT_REPOSITORY"
OUTPUT_REPOSITORY="$(cd "$OUTPUT_REPOSITORY" && pwd)"
ANALYSIS_OUTPUT="$OUTPUT_REPOSITORY"

if [[ ! -f "$ROOT_DIR/.env" ]]; then
    cp "$ROOT_DIR/.env.example" "$ROOT_DIR/.env"
fi

export SOURCE_REPOSITORY OUTPUT_REPOSITORY ANALYSIS_OUTPUT
cd "$ROOT_DIR"

run_compose() {
    if [[ "${COMPOSE[0]}" == "sudo" ]]; then
        sudo env \
            "SOURCE_REPOSITORY=$SOURCE_REPOSITORY" \
            "OUTPUT_REPOSITORY=$OUTPUT_REPOSITORY" \
            "ANALYSIS_OUTPUT=$ANALYSIS_OUTPUT" \
            "${COMPOSE[@]:1}" "$@"
    else
        "${COMPOSE[@]}" "$@"
    fi
}

run_compose -f docker-compose.yml -f compose.analysis.override.yml \
    down --remove-orphans

POSTGRES_DB_VALUE="$(env_value POSTGRES_DB legacy_discovery)"
POSTGRES_USER_VALUE="$(env_value POSTGRES_USER legacy)"
POSTGRES_PASSWORD_VALUE="$(env_value POSTGRES_PASSWORD change-me)"
configure_local_postgres \
    "$POSTGRES_DB_VALUE" \
    "$POSTGRES_USER_VALUE" \
    "$POSTGRES_PASSWORD_VALUE"

run_compose -f docker-compose.yml -f compose.analysis.override.yml up -d --build

echo "Attesa disponibilità dell'API..."
for _ in {1..60}; do
    if curl -fsS http://localhost:8081/api/system/status >/dev/null 2>&1; then
        echo "Reverse Code avviato:"
        echo "  Frontend: http://localhost:5173"
        echo "  Backend:  http://localhost:8081"
        echo "  Neo4j:    http://localhost:7474"
        echo "  Sorgenti: $SOURCE_REPOSITORY -> /input/legacy-app"
        echo "  Output:   $OUTPUT_REPOSITORY -> /app/rag-output"
        exit 0
    fi
    sleep 3
done

echo "L'API non è diventata disponibile entro 3 minuti." >&2
run_compose -f docker-compose.yml -f compose.analysis.override.yml logs --tail=150 backend >&2
exit 1
