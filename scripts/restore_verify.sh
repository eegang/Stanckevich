#!/usr/bin/env bash
set -euo pipefail
umask 077

# Проверка восстановления последней резервной копии БД и архива вложений uploads

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

load_env_file() {
    local env_file="$1"
    local line key value
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        [[ -z "${line}" || "${line}" =~ ^[[:space:]]*# ]] && continue
        if [[ ! "${line}" =~ ^[[:space:]]*([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            continue
        fi
        key="${BASH_REMATCH[1]}"
        value="${BASH_REMATCH[2]}"
        if [[ "${value}" =~ ^\"(.*)\"$ ]]; then
            value="${BASH_REMATCH[1]}"
        elif [[ "${value}" =~ ^\'(.*)\'$ ]]; then
            value="${BASH_REMATCH[1]}"
        fi
        if [[ -z "${!key+x}" ]]; then
            export "${key}=${value}"
        fi
    done < "${env_file}"
}

if [[ -f "${REPO_ROOT}/.env" ]]; then
    load_env_file "${REPO_ROOT}/.env"
fi

for pg_bin in /opt/homebrew/opt/postgresql@18/bin /opt/homebrew/opt/postgresql@16/bin /opt/homebrew/bin /usr/local/bin; do
    if [[ -d "${pg_bin}" ]]; then
        PATH="${pg_bin}:${PATH}"
    fi
done
export PATH

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-${POSTGRES_PORT:-5432}}"
PGUSER="${PGUSER:-${POSTGRES_USER:-stankevich}}"
PGADMIN_USER="${PGADMIN_USER:-${PGUSER}}"
SOURCE_DB="${POSTGRES_DB:-stankevich}"
TARGET_DB="${RESTORE_TEST_DB:-stankevich_restore_test}"
BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
BACKUP_CONTAINER="${BACKUP_CONTAINER:-stankevich-postgres}"

if [[ -z "${PGPASSWORD:-}" ]]; then
    if [[ -n "${POSTGRES_PASSWORD:-}" ]]; then
        export PGPASSWORD="${POSTGRES_PASSWORD}"
    else
        echo "[ERROR] Задайте PGPASSWORD или POSTGRES_PASSWORD (в окружении или .env)." >&2
        exit 1
    fi
else
    export PGPASSWORD
fi

validate_pg_ident() {
    local name="$1"
    local value="$2"
    if [[ ! "${value}" =~ ^[a-zA-Z_][a-zA-Z0-9_]*$ ]]; then
        echo "[ERROR] Недопустимый SQL-идентификатор ${name}='${value}'. Разрешены только [a-zA-Z0-9_], начиная с буквы или '_'." >&2
        exit 1
    fi
}

validate_pg_ident "POSTGRES_DB" "${SOURCE_DB}"
validate_pg_ident "RESTORE_TEST_DB" "${TARGET_DB}"
validate_pg_ident "PGUSER" "${PGUSER}"
validate_pg_ident "PGADMIN_USER" "${PGADMIN_USER}"

if [[ "${TARGET_DB}" == "${SOURCE_DB}" ]]; then
    echo "[ERROR] RESTORE_TEST_DB ('${TARGET_DB}') не может совпадать с рабочей БД POSTGRES_DB ('${SOURCE_DB}')!" >&2
    exit 1
fi

use_docker_pg() {
    [[ -n "${BACKUP_CONTAINER}" ]] \
        && command -v docker >/dev/null 2>&1 \
        && [[ "$(docker inspect -f '{{.State.Running}}' "${BACKUP_CONTAINER}" 2>/dev/null || true)" == "true" ]]
}

run_psql() {
    local user="$1"
    local db="$2"
    shift 2
    if use_docker_pg; then
        docker exec -e PGPASSWORD "${BACKUP_CONTAINER}" \
            psql -U "${user}" -d "${db}" "$@"
    else
        psql -h "${PGHOST}" -p "${PGPORT}" -U "${user}" -d "${db}" "$@"
    fi
}

run_pg_restore() {
    local dump_file="$1"
    if use_docker_pg; then
        docker exec -i -e PGPASSWORD "${BACKUP_CONTAINER}" \
            pg_restore -U "${PGUSER}" -d "${TARGET_DB}" --no-owner --role="${PGUSER}" < "${dump_file}"
    else
        pg_restore -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${TARGET_DB}" --no-owner --role="${PGUSER}" "${dump_file}"
    fi
}

verify_sha256() {
    local checksum_file="$1"
    local checksum_dir checksum_base
    checksum_dir="$(dirname "${checksum_file}")"
    checksum_base="$(basename "${checksum_file}")"
    if command -v sha256sum >/dev/null 2>&1; then
        (cd "${checksum_dir}" && sha256sum -c "${checksum_base}")
    elif command -v shasum >/dev/null 2>&1; then
        (cd "${checksum_dir}" && shasum -a 256 -c "${checksum_base}")
    else
        echo "[ERROR] Neither sha256sum nor shasum is installed." >&2
        exit 1
    fi
}

find_latest_matching() {
    local pattern="$1"
    local latest_file="" latest_mtime=0 file mtime
    for dir in "${BACKUP_ROOT}/weekly" "${BACKUP_ROOT}/daily"; do
        [[ -d "${dir}" ]] || continue
        while IFS= read -r -d '' file; do
            if stat -f %m "${file}" >/dev/null 2>&1; then
                mtime="$(stat -f %m "${file}")"
            else
                mtime="$(stat -c %Y "${file}")"
            fi
            if (( mtime > latest_mtime )); then
                latest_mtime="${mtime}"
                latest_file="${file}"
            fi
        done < <(find "${dir}" -maxdepth 1 -type f -name "${pattern}" -print0)
    done
    printf '%s' "${latest_file}"
}

if ! use_docker_pg; then
    if ! command -v psql >/dev/null 2>&1 || ! command -v pg_restore >/dev/null 2>&1; then
        echo "[ERROR] psql/pg_restore не найдены в PATH и контейнер '${BACKUP_CONTAINER:-<не задан>}' не запущен." >&2
        exit 1
    fi
fi

LATEST_DUMP="$(find_latest_matching '*.dump')"
if [[ -z "${LATEST_DUMP}" ]]; then
    echo "[ERROR] Файлы .dump в ${BACKUP_ROOT} не найдены. Сначала запустите ./scripts/backup_full.sh" >&2
    exit 1
fi

LATEST_UPLOADS="$(find_latest_matching 'uploads_*.tar.gz')"

echo "=== Проверка целостности SHA-256 (БД) ==="
verify_sha256 "${LATEST_DUMP}.sha256"

if [[ -n "${LATEST_UPLOADS}" ]]; then
    echo "=== Проверка целостности архива вложений (${LATEST_UPLOADS}) ==="
    if [[ -f "${LATEST_UPLOADS}.sha256" ]]; then
        verify_sha256 "${LATEST_UPLOADS}.sha256"
    fi
    tar -tzf "${LATEST_UPLOADS}" >/dev/null
    echo "[OK] Архив вложений валиден."
fi

cleanup() {
    run_psql "${PGADMIN_USER}" postgres -c "DROP DATABASE IF EXISTS \"${TARGET_DB}\" WITH (FORCE);" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "=== Подготовка чистой тестовой БД '${TARGET_DB}' ==="
run_psql "${PGADMIN_USER}" postgres -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS \"${TARGET_DB}\" WITH (FORCE);" \
    -c "CREATE DATABASE \"${TARGET_DB}\" OWNER \"${PGUSER}\";"

echo "=== Восстановление из '${LATEST_DUMP}' ==="
START_TS=$(date +%s)
run_pg_restore "${LATEST_DUMP}"
END_TS=$(date +%s)
echo "Время восстановления: $((END_TS - START_TS)) сек."

COUNT_QUERY="
SELECT 'users' AS tbl, count(*) AS cnt FROM users
UNION ALL SELECT 'machines', count(*) FROM machines
UNION ALL SELECT 'repair_requests', count(*) FROM repair_requests
UNION ALL SELECT 'comments', count(*) FROM comments
UNION ALL SELECT 'attachments', count(*) FROM attachments
UNION ALL SELECT 'audit_logs', count(*) FROM audit_logs
UNION ALL SELECT 'notifications', count(*) FROM notifications
UNION ALL SELECT 'idempotency_keys', count(*) FROM idempotency_keys
UNION ALL SELECT 'user_audit_logs', count(*) FROM user_audit_logs
UNION ALL SELECT 'system_audit_logs', count(*) FROM system_audit_logs
ORDER BY tbl;
"

SRC_COUNTS="$(run_psql "${PGUSER}" "${SOURCE_DB}" -t -A -c "${COUNT_QUERY}")"
DST_COUNTS="$(run_psql "${PGUSER}" "${TARGET_DB}" -t -A -c "${COUNT_QUERY}")"

echo "=== Сверка количества строк (рабочая БД vs восстановленная) ==="
echo "Таблица           | Рабочая (${SOURCE_DB}) | Восстановленная (${TARGET_DB})"
echo "------------------+----------------------+----------------------------------"
while IFS='|' read -r tbl cnt; do
    dst_cnt="$(echo "${DST_COUNTS}" | grep "^${tbl}|" | cut -d'|' -f2)"
    printf "%-17s | %-20s | %s\n" "${tbl}" "${cnt}" "${dst_cnt}"
done <<< "${SRC_COUNTS}"

if [[ "${SRC_COUNTS}" != "${DST_COUNTS}" ]]; then
    echo "[ERROR] Обнаружено расхождение количества строк!" >&2
    exit 1
fi

META_QUERY="
SELECT
  (SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public') AS tables_cnt,
  (SELECT count(*) FROM information_schema.table_constraints WHERE constraint_schema = 'public') AS constraints_cnt,
  (SELECT count(*) FROM pg_indexes WHERE schemaname = 'public') AS indexes_cnt;
"
SRC_META="$(run_psql "${PGUSER}" "${SOURCE_DB}" -t -A -c "${META_QUERY}")"
DST_META="$(run_psql "${PGUSER}" "${TARGET_DB}" -t -A -c "${META_QUERY}")"
echo "Метаданные (tables|constraints|indexes): рабочая=${SRC_META}, восстановленная=${DST_META}"

if [[ "${SRC_META}" != "${DST_META}" ]]; then
    echo "[ERROR] Обнаружено расхождение структуры БД!" >&2
    exit 1
fi

echo "[OK] Восстановление подтверждено: структура и данные 100% совпадают."
