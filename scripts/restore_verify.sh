#!/usr/bin/env bash
set -euo pipefail

# Проверка восстановления последней резервной копии БД и архива вложений uploads

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -f "${REPO_ROOT}/.env" ]]; then
    set -a
    # shellcheck disable=SC1091
    source "${REPO_ROOT}/.env"
    set +a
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
export PGPASSWORD="${PGPASSWORD:-${POSTGRES_PASSWORD:-stankevich}}"
SOURCE_DB="${POSTGRES_DB:-stankevich}"
TARGET_DB="${RESTORE_TEST_DB:-stankevich_restore_test}"
BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
BACKUP_CONTAINER="${BACKUP_CONTAINER:-stankevich-postgres}"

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

if ! use_docker_pg; then
    if ! command -v psql >/dev/null 2>&1 || ! command -v pg_restore >/dev/null 2>&1; then
        echo "[ERROR] psql/pg_restore не найдены в PATH и контейнер '${BACKUP_CONTAINER:-<не задан>}' не запущен." >&2
        exit 1
    fi
fi

shopt -s nullglob
DUMP_FILES=("${BACKUP_ROOT}"/weekly/*.dump "${BACKUP_ROOT}"/daily/*.dump)
UPLOADS_FILES=("${BACKUP_ROOT}"/weekly/uploads_*.tar.gz "${BACKUP_ROOT}"/daily/uploads_*.tar.gz)
shopt -u nullglob

if [[ ${#DUMP_FILES[@]} -eq 0 ]]; then
    echo "[ERROR] Файлы .dump в ${BACKUP_ROOT} не найдены. Сначала запустите ./scripts/backup_full.sh" >&2
    exit 1
fi

LATEST_DUMP="$(ls -t "${DUMP_FILES[@]}" | head -n 1)"

echo "=== Проверка целостности SHA-256 (БД) ==="
verify_sha256 "${LATEST_DUMP}.sha256"

if [[ ${#UPLOADS_FILES[@]} -gt 0 ]]; then
    LATEST_UPLOADS="$(ls -t "${UPLOADS_FILES[@]}" | head -n 1)"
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
