#!/usr/bin/env bash
set -euo pipefail

# Ежедневное резервное копирование PostgreSQL (custom format + ротация 7 дней + S3 3-2-1)

export PATH="/opt/homebrew/opt/postgresql@18/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-stankevich}"
export PGPASSWORD="${PGPASSWORD:-stankevich}"
DB_NAME="${POSTGRES_DB:-stankevich}"

BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
DAILY_DIR="${BACKUP_ROOT}/daily"
RETENTION_DAYS="${BACKUP_DAILY_RETENTION_DAYS:-7}"
TIMESTAMP="$(date +%Y%m%d_%H%M%S)"
DUMP_FILE="${DAILY_DIR}/${DB_NAME}_daily_${TIMESTAMP}.dump"

mkdir -p "${DAILY_DIR}"

echo "[$(date -Iseconds)] Старт ежедневного резервного копирования БД '${DB_NAME}'..."
pg_dump -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -Fc -Z 6 -f "${DUMP_FILE}" "${DB_NAME}"
shasum -a 256 "${DUMP_FILE}" > "${DUMP_FILE}.sha256"
pg_restore -l "${DUMP_FILE}" >/dev/null

find "${DAILY_DIR}" -type f \( -name "*.dump" -o -name "*.sha256" \) -mtime +"${RETENTION_DAYS}" -delete || true

SIZE_HUMAN="$(du -h "${DUMP_FILE}" | awk '{print $1}')"
echo "[$(date -Iseconds)] Ежедневный дамп создан: ${DUMP_FILE} (${SIZE_HUMAN})"

if [[ -n "${S3_BUCKET:-}" ]] && command -v aws >/dev/null 2>&1; then
    AWS_ARGS=()
    [[ -n "${S3_ENDPOINT:-}" ]] && AWS_ARGS+=(--endpoint-url "${S3_ENDPOINT}")
    aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}" "s3://${S3_BUCKET}/stankevich/daily/"
    aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}.sha256" "s3://${S3_BUCKET}/stankevich/daily/"
fi
