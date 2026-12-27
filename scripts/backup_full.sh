#!/usr/bin/env bash
set -euo pipefail
umask 077

# Еженедельное полное резервное копирование PostgreSQL (pg_dump -Fc -Z 9) и вложений uploads
# Правило 3-2-1: локальная копия + синхронизация в облачное S3-хранилище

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
export PGPASSWORD="${PGPASSWORD:-${POSTGRES_PASSWORD:-stankevich}}"
DB_NAME="${POSTGRES_DB:-stankevich}"
BACKUP_CONTAINER="${BACKUP_CONTAINER:-stankevich-postgres}"
UPLOADS_VOLUME="${UPLOADS_VOLUME:-stanckevich_uploads}"
UPLOAD_DIR="${UPLOAD_DIR:-${REPO_ROOT}/backend/uploads}"

BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
WEEKLY_DIR="${BACKUP_ROOT}/weekly"
RETENTION_DAYS="${BACKUP_WEEKLY_RETENTION_DAYS:-28}"
TIMESTAMP="$(date -u +%Y%m%d_%H%M%S)"
DUMP_FILE="${WEEKLY_DIR}/${DB_NAME}_full_${TIMESTAMP}.dump"
UPLOADS_ARCHIVE="${WEEKLY_DIR}/uploads_full_${TIMESTAMP}.tar.gz"

use_docker_pg() {
    [[ -n "${BACKUP_CONTAINER}" ]] \
        && command -v docker >/dev/null 2>&1 \
        && [[ "$(docker inspect -f '{{.State.Running}}' "${BACKUP_CONTAINER}" 2>/dev/null || true)" == "true" ]]
}

sha256_file() {
    local file_path="$1"
    local file_dir file_base
    file_dir="$(dirname "${file_path}")"
    file_base="$(basename "${file_path}")"
    if command -v sha256sum >/dev/null 2>&1; then
        (cd "${file_dir}" && sha256sum "${file_base}")
    elif command -v shasum >/dev/null 2>&1; then
        (cd "${file_dir}" && shasum -a 256 "${file_base}")
    else
        echo "[ERROR] Neither sha256sum nor shasum is installed." >&2
        exit 1
    fi
}

backup_uploads() {
    local target_archive="$1"
    local target_dir abs_target_dir archive_base
    target_dir="$(dirname "${target_archive}")"
    abs_target_dir="$(cd "${target_dir}" && pwd)"
    archive_base="$(basename "${target_archive}")"

    if [[ -n "${UPLOADS_VOLUME}" ]] \
        && command -v docker >/dev/null 2>&1 \
        && docker volume inspect "${UPLOADS_VOLUME}" >/dev/null 2>&1; then
        echo "[INFO] Архивация Docker volume '${UPLOADS_VOLUME}'..."
        docker run --rm \
            -v "${UPLOADS_VOLUME}:/data:ro" \
            -v "${abs_target_dir}:/backup" \
            alpine:3.21 tar -czf "/backup/${archive_base}" -C /data .
    elif [[ -d "${UPLOAD_DIR}" ]]; then
        echo "[INFO] Архивация локального каталога вложений '${UPLOAD_DIR}'..."
        tar -czf "${target_archive}" -C "${UPLOAD_DIR}" .
    else
        echo "[WARN] Volume '${UPLOADS_VOLUME}' и каталог '${UPLOAD_DIR}' не найдены — архивация вложений пропущена."
        return 1
    fi

    tar -tzf "${target_archive}" >/dev/null
    sha256_file "${target_archive}" > "${target_archive}.sha256"
    chmod 600 "${target_archive}" "${target_archive}.sha256"
    local uploads_size uploads_sha
    uploads_size="$(du -h "${target_archive}" | awk '{print $1}')"
    uploads_sha="$(awk '{print $1}' "${target_archive}.sha256")"
    echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Архив вложений создан: ${target_archive} (${uploads_size}), SHA-256: ${uploads_sha}"
    return 0
}

mkdir -p "${WEEKLY_DIR}"

echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Старт полного резервного копирования БД '${DB_NAME}'..."
if use_docker_pg; then
    echo "[INFO] Используется Docker-контейнер PostgreSQL: ${BACKUP_CONTAINER}"
    docker exec -e PGPASSWORD "${BACKUP_CONTAINER}" \
        pg_dump -U "${PGUSER}" -Fc -Z 9 "${DB_NAME}" > "${DUMP_FILE}"
    docker exec -i -e PGPASSWORD "${BACKUP_CONTAINER}" \
        pg_restore -l < "${DUMP_FILE}" >/dev/null
else
    if ! command -v pg_dump >/dev/null 2>&1 || ! command -v pg_restore >/dev/null 2>&1; then
        echo "[ERROR] pg_dump/pg_restore не найдены в PATH и контейнер '${BACKUP_CONTAINER:-<не задан>}' не запущен." >&2
        exit 1
    fi
    pg_dump -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -Fc -Z 9 -f "${DUMP_FILE}" "${DB_NAME}"
    pg_restore -l "${DUMP_FILE}" >/dev/null
fi

sha256_file "${DUMP_FILE}" > "${DUMP_FILE}.sha256"
chmod 600 "${DUMP_FILE}" "${DUMP_FILE}.sha256"

UPLOADS_BACKED_UP=false
if backup_uploads "${UPLOADS_ARCHIVE}"; then
    UPLOADS_BACKED_UP=true
fi

# Ротация локальных копий старше RETENTION_DAYS
find "${WEEKLY_DIR}" -type f \( -name "*.dump" -o -name "*.tar.gz" -o -name "*.sha256" \) -mtime +"${RETENTION_DAYS}" -delete || true

SIZE_HUMAN="$(du -h "${DUMP_FILE}" | awk '{print $1}')"
SHA_VALUE="$(awk '{print $1}' "${DUMP_FILE}.sha256")"
echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Локальный полный дамп создан: ${DUMP_FILE} (${SIZE_HUMAN}), SHA-256: ${SHA_VALUE}"

# Облачная копия (правило 3-2-1)
if [[ -n "${S3_BUCKET:-}" ]]; then
    S3_TARGET="s3://${S3_BUCKET}/stankevich/weekly/"
    if command -v aws >/dev/null 2>&1; then
        AWS_ARGS=()
        [[ -n "${S3_ENDPOINT:-}" ]] && AWS_ARGS+=(--endpoint-url "${S3_ENDPOINT}")
        aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}" "${S3_TARGET}"
        aws "${AWS_ARGS[@]}" s3 cp "${DUMP_FILE}.sha256" "${S3_TARGET}"
        if [[ "${UPLOADS_BACKED_UP}" == "true" ]]; then
            aws "${AWS_ARGS[@]}" s3 cp "${UPLOADS_ARCHIVE}" "${S3_TARGET}"
            aws "${AWS_ARGS[@]}" s3 cp "${UPLOADS_ARCHIVE}.sha256" "${S3_TARGET}"
        fi
        echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Облачная копия загружена в ${S3_TARGET}"
    else
        echo "[WARN] S3_BUCKET задан, но утилита aws CLI не найдена — облачная выгрузка пропущена."
    fi
else
    echo "[INFO] S3_BUCKET не задан — для облачной выгрузки (3-2-1) задайте S3_BUCKET в .env."
fi
