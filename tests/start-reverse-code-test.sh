#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source <(sed -n '/^install_packages() {/,/^env_value() {/p' "$root/start-reverse-code.sh" | sed '$d')

log="$(mktemp)"
trap 'rm -f "$log"' EXIT

command() {
    if [[ "$1" == "-v" ]]; then
        case "$2" in
            apt-get|dnf|yum|zypper|apk) [[ "$2" == "${package_manager:-apt-get}" ]]; return ;;
            node|npm|psql|curl|pg_config) return 0 ;;
            docker) [[ "${docker_present:-yes}" == yes ]]; return ;;
            pg_isready) [[ "${server_running:-no}" == yes ]]; return ;;
            docker-compose) return 1 ;;
        esac
    fi
    builtin command "$@"
}

run_as_root() {
    printf '%s\n' "$*" >>"$log"
    if [[ "${fail_compose_plugin:-no}" == yes && "$*" == *"docker-compose-plugin" ]]; then
        return 1
    fi
}

docker() {
    [[ "${compose_present:-yes}" == yes ]]
}

dpkg-query() {
    [[ "${containerd_io_present:-no}" == yes ]] && printf 'installed'
}

pg_config() {
    printf 'PostgreSQL 19.0\n'
}

pg_isready() {
    [[ "${server_running:-no}" == yes ]]
}

run_as_postgres() {
    printf '160004\n'
}

postgres_sharedir() {
    [[ "${vector_present:-yes}" == yes ]]
}

assert_log() {
    local expected="$1"
    if [[ "$(cat "$log")" != "$expected" ]]; then
        printf 'Unexpected package commands:\n%s\n' "$(cat "$log")" >&2
        exit 1
    fi
}

vector_present=no install_packages
assert_log $'apt-get update\napt-get install -y postgresql-19-pgvector'

: >"$log"
server_running=yes vector_present=no install_packages
assert_log $'apt-get update\napt-get install -y postgresql-16-pgvector'

: >"$log"
docker_present=no containerd_io_present=yes install_packages
assert_log $'apt-get update\napt-get install -y docker-ce'

: >"$log"
docker_present=no containerd_io_present=no install_packages
assert_log $'apt-get update\napt-get install -y docker.io'

: >"$log"
compose_present=no install_packages
assert_log $'apt-get update\napt-get install -y --no-install-recommends docker-compose-plugin'

: >"$log"
compose_present=no fail_compose_plugin=yes install_packages
assert_log $'apt-get update\napt-get install -y --no-install-recommends docker-compose-plugin\napt-get install -y --no-install-recommends docker-compose-v2'

for manager in dnf yum; do
    : >"$log"
    package_manager="$manager" install_packages
    assert_log "$manager install -y nodejs npm postgresql-server postgresql pgvector curl
postgresql-setup $([[ "$manager" == dnf ]] && printf '%s' --initdb || printf '%s' initdb)"

    : >"$log"
    package_manager="$manager" docker_present=no install_packages
    assert_log "$manager install -y moby-engine nodejs npm postgresql-server postgresql pgvector curl
postgresql-setup $([[ "$manager" == dnf ]] && printf '%s' --initdb || printf '%s' initdb)"
done

: >"$log"
package_manager=zypper install_packages
assert_log $'zypper --non-interactive install nodejs npm postgresql postgresql-server curl\nzypper --non-interactive install pgvector'

: >"$log"
package_manager=zypper docker_present=no compose_present=no install_packages
assert_log $'zypper --non-interactive install docker docker-compose nodejs npm postgresql postgresql-server curl\nzypper --non-interactive install pgvector'

: >"$log"
package_manager=apk install_packages
assert_log $'apk add nodejs npm postgresql postgresql-client curl\napk add pgvector'

: >"$log"
package_manager=apk docker_present=no compose_present=no install_packages
assert_log $'apk add docker docker-cli-compose nodejs npm postgresql postgresql-client curl\napk add pgvector'

printf 'Launcher package selection tests passed.\n'
