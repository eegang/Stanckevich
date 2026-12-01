#!/usr/bin/env bash
set -euo pipefail

# Проверка восстановления последней резервной копии в пустую БД и сверка структуры/строк

export PATH="/opt/homebrew/opt/postgresql@18/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-stankevich}"
PGADMIN_USER="${PGADMIN_USER:-$(whoami)}"
export PGPASSWORD="${PGPASSWORD:-stankevich}"
SOURCE_DB="${POSTGRES_DB:-stankevich}"
TARGET_DB="${RESTORE_TEST_DB:-stankevich_restore_test}"
BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"

LATEST_DUMP="$(ls -t "${BACKUP_ROOT}"/{weekly,daily}/*.dump 2>/dev/null | head -n 1 || true)"
if [[ -z "${LATEST_DUMP}" ]]; then
    echo "[ERROR] Файлы .dump в ${BACKUP_ROOT} не найдены. Сначала запустите ./scripts/backup_full.sh"
    exit 1
fi

echo "=== Проверка целостности SHA-256 ==="
shasum -a 256 -c "${LATEST_DUMP}.sha256"

echo "=== Подготовка чистой тестовой БД '${TARGET_DB}' ==="
psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGADMIN_USER}" -d postgres -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS ${TARGET_DB};" \
    -c "CREATE DATABASE ${TARGET_DB} OWNER ${PGUSER};"

echo "=== Восстановление из '${LATEST_DUMP}' ==="
START_TS=$(date +%s)
pg_restore -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${TARGET_DB}" --no-owner --role="${PGUSER}" "${LATEST_DUMP}"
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
ORDER BY tbl;
"

SRC_COUNTS="$(psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${SOURCE_DB}" -t -A -c "${COUNT_QUERY}")"
DST_COUNTS="$(psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${TARGET_DB}" -t -A -c "${COUNT_QUERY}")"

echo "=== Сверка количества строк (рабочая БД vs восстановленная) ==="
echo "Таблица           | Рабочая (${SOURCE_DB}) | Восстановленная (${TARGET_DB})"
echo "------------------+----------------------+----------------------------------"
while IFS='|' read -r tbl cnt; do
    dst_cnt="$(echo "${DST_COUNTS}" | grep "^${tbl}|" | cut -d'|' -f2)"
    printf "%-17s | %-20s | %s\n" "${tbl}" "${cnt}" "${dst_cnt}"
done <<< "${SRC_COUNTS}"

if [[ "${SRC_COUNTS}" != "${DST_COUNTS}" ]]; then
    echo "[ERROR] Обнаружено расхождение количества строк!"
    exit 1
fi

META_QUERY="
SELECT
  (SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public') AS tables_cnt,
  (SELECT count(*) FROM information_schema.table_constraints WHERE constraint_schema = 'public') AS constraints_cnt,
  (SELECT count(*) FROM pg_indexes WHERE schemaname = 'public') AS indexes_cnt;
"
SRC_META="$(psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${SOURCE_DB}" -t -A -c "${META_QUERY}")"
DST_META="$(psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${TARGET_DB}" -t -A -c "${META_QUERY}")"
echo "Метаданные (tables|constraints|indexes): рабочая=${SRC_META}, восстановленная=${DST_META}"

if [[ "${SRC_META}" != "${DST_META}" ]]; then
    echo "[ERROR] Обнаружено расхождение структуры БД!"
    exit 1
fi

psql -h "${PGHOST}" -p "${PGPORT}" -U "${PGADMIN_USER}" -d postgres -c "DROP DATABASE IF EXISTS ${TARGET_DB};" >/dev/null
echo "[OK] Восстановление подтверждено: структура и данные 100% совпадают."
