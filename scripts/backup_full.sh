#!/usr/bin/env bash
set -euo pipefail

# Еженедельное полное резервное копирование PostgreSQL (pg_dump -Fc -Z 9)
# Правило 3-2-1: локальная копия + синхронизация в облачное S3-хранилище

export PATH="/opt/homebrew/opt/postgresql@18/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-stankevich}"
export PGPASSWORD="${PGPASSWORD:-stankevich}"
DB_NAME="${POSTGRES_DB:-stankevich}"

BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
WEEKLY_DIR="${BACKUP_ROOT}/weekly"
RETENTION_DAYS="${BACKUP_WEEKLY_RETENTION_DAYS:-28}"
TIMESTAMP="$(date +%Y%m%d_%H%M%S)"
DUMP_FILE="${WEEKLY_DIR}/${DB_NAME}_full_${TIMESTAMP}.dump"

mkdir -p "${WEEKLY_DIR}"

echo "[$(date -Iseconds)] Старт полного резервного копирования БД '${DB_NAME}'..."
pg_dump -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -Fc -Z 9 -f "${DUMP_FILE}" "${DB_NAME}"
shasum -a 256 "${DUMP_FILE}" > "${DUMP_FILE}.sha256"

# Проверка читаемости оглавления архива
pg_restore -l "${DUMP_FILE}" >/dev/null

# Ротация локальных копий старше RETENTION_DAYS
find "${WEEKLY_DIR}" -type f \( -name "*.dump" -o -name "*.sha256" \) -mtime +"${RETENTION_DAYS}" -delete || true

SIZE_HUMAN="$(du -h "${DUMP_FILE}" | awk '{print $1}')"
SHA_VALUE="$(awk '{print $1}' "${DUMP_FILE}.sha256")"
echo "[$(date -Iseconds)] Локальный полный дамп создан: ${DUMP_FILE} (${SIZE_HUMAN}), SHA-256: ${SHA_VALUE}"

# Облачная копия (правило 3-2-1)
if [[ -n "${S3_BUCKET:-}" ]]; then
    S3_TARGET="s3://${S3_BUCKET}/stankevich/weekly/"
    if command -v aws >/dev/null 2>&1; then
        AWS_ARGS=()
        [[ -n "${S3_ENDPOINT:-}" ]] && AWS_ARGS+=(--endpoint-url "${S3_ENDPOINT}")
        aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}" "${S3_TARGET}"
        aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}.sha256" "${S3_TARGET}"
        echo "[$(date -Iseconds)] Облачная копия загружена в ${S3_TARGET}"
    else
        echo "[WARN] S3_BUCKET задан, но утилита aws CLI не найдена — облачная выгрузка пропущена."
    fi
else
    echo "[INFO] S3_BUCKET не задан — для облачной выгрузки (3-2-1) задайте S3_BUCKET в .env."
fi
