#!/usr/bin/env bash
set -euo pipefail
umask 077

# Еженедельное полное резервное копирование PostgreSQL (pg_dump -Fc -Z 9) и вложений uploads
# Правило 3-2-1: локальная копия + шифрованная синхронизация в облачное S3-хранилище

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

load_env_file() {
    local env_file="$1"
    local line key value
    while IFS= read -r line || [[ -n "${line}" ]]; do
        # Strip trailing CR (CRLF tolerance)
        line="${line%$'\r'}"
        # Skip empty lines and comments
        [[ -z "${line}" || "${line}" =~ ^[[:space:]]*# ]] && continue
        # Must match KEY=VALUE
        if [[ ! "${line}" =~ ^[[:space:]]*([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            continue
        fi
        key="${BASH_REMATCH[1]}"
        value="${BASH_REMATCH[2]}"
        # Strip matching surrounding single or double quotes literally (no eval/expansion)
        if [[ "${value}" =~ ^\"(.*)\"$ ]]; then
            value="${BASH_REMATCH[1]}"
        elif [[ "${value}" =~ ^\'(.*)\'$ ]]; then
            value="${BASH_REMATCH[1]}"
        fi
        # Respect already-exported environment variables over .env defaults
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
DB_NAME="${POSTGRES_DB:-stankevich}"
BACKUP_CONTAINER="${BACKUP_CONTAINER:-stankevich-postgres}"
BACKEND_CONTAINER="${BACKEND_CONTAINER:-}"
UPLOADS_VOLUME="${UPLOADS_VOLUME:-}"
UPLOAD_DIR="${UPLOAD_DIR:-${REPO_ROOT}/backend/uploads}"
S3_SSE="${S3_SSE:-AES256}"
BACKUP_AGE_RECIPIENT="${BACKUP_AGE_RECIPIENT:-}"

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

BACKUP_ROOT="${BACKUP_LOCAL_DIR:-./backups}"
WEEKLY_DIR="${BACKUP_ROOT}/weekly"
RETENTION_DAYS="${BACKUP_WEEKLY_RETENTION_DAYS:-28}"
TIMESTAMP="$(date -u +%Y%m%d_%H%M%S)"
DUMP_FILE="${WEEKLY_DIR}/${DB_NAME}_full_${TIMESTAMP}.dump"
UPLOADS_ARCHIVE="${WEEKLY_DIR}/uploads_full_${TIMESTAMP}.tar.gz"
ALPINE_IMAGE="alpine:3.21.3"

use_docker_pg() {
    [[ -n "${BACKUP_CONTAINER}" ]] \
        && command -v docker >/dev/null 2>&1 \
        && [[ "$(docker inspect -f '{{.State.Running}}' "${BACKUP_CONTAINER}" 2>/dev/null || true)" == "true" ]]
}

detect_uploads_volume() {
    if [[ -n "${UPLOADS_VOLUME}" ]] && command -v docker >/dev/null 2>&1; then
        if docker volume inspect "${UPLOADS_VOLUME}" >/dev/null 2>&1; then
            echo "${UPLOADS_VOLUME}"
            return 0
        fi
    fi
    if command -v docker >/dev/null 2>&1; then
        local candidate=""
        if [[ -n "${BACKEND_CONTAINER}" ]]; then
            candidate="$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/uploads"}}{{.Name}}{{end}}{{end}}' "${BACKEND_CONTAINER}" 2>/dev/null || true)"
        fi
        if [[ -z "${candidate}" ]] && [[ -f "${REPO_ROOT}/docker-compose.yml" ]]; then
            local cid
            cid="$(docker compose -f "${REPO_ROOT}/docker-compose.yml" ps -q backend 2>/dev/null || true)"
            if [[ -n "${cid}" ]]; then
                candidate="$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/uploads"}}{{.Name}}{{end}}{{end}}' "${cid}" 2>/dev/null || true)"
            fi
        fi
        if [[ -n "${candidate}" ]] && docker volume inspect "${candidate}" >/dev/null 2>&1; then
            echo "${candidate}"
            return 0
        fi
    fi
    return 1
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
    local target_dir abs_target_dir archive_base resolved_volume=""
    target_dir="$(dirname "${target_archive}")"
    abs_target_dir="$(cd "${target_dir}" && pwd)"
    archive_base="$(basename "${target_archive}")"

    resolved_volume="$(detect_uploads_volume || true)"
    if [[ -n "${resolved_volume}" ]]; then
        echo "[INFO] Архивация Docker volume '${resolved_volume}'..."
        docker run --rm \
            -v "${resolved_volume}:/data:ro" \
            -v "${abs_target_dir}:/backup" \
            "${ALPINE_IMAGE}" tar -czf "/backup/${archive_base}" -C /data .
    elif [[ -d "${UPLOAD_DIR}" ]]; then
        echo "[INFO] Архивация локального каталога вложений '${UPLOAD_DIR}'..."
        tar -czf "${target_archive}" -C "${UPLOAD_DIR}" .
    else
        echo "[ERROR] Не найден ни Docker volume для /app/uploads (задайте UPLOADS_VOLUME), ни каталог '${UPLOAD_DIR}'." >&2
        exit 1
    fi

    tar -tzf "${target_archive}" >/dev/null
    sha256_file "${target_archive}" > "${target_archive}.sha256"
    chmod 600 "${target_archive}" "${target_archive}.sha256"
    local uploads_size uploads_sha
    uploads_size="$(du -h "${target_archive}" | awk '{print $1}')"
    uploads_sha="$(awk '{print $1}' "${target_archive}.sha256")"
    echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Архив вложений создан: ${target_archive} (${uploads_size}), SHA-256: ${uploads_sha}"
}

TMP_AGE_FILES=()
cleanup_tmp_files() {
    if [[ ${#TMP_AGE_FILES[@]} -eq 0 ]]; then
        return 0
    fi
    local f
    for f in "${TMP_AGE_FILES[@]}"; do
        [[ -n "${f}" && -f "${f}" ]] && rm -f "${f}" || true
    done
}
trap cleanup_tmp_files EXIT

upload_to_s3() {
    local file_path="$1"
    local s3_target="$2"
    local upload_path="${file_path}"
    local encrypted_tmp=""
    if [[ -n "${BACKUP_AGE_RECIPIENT}" ]]; then
        if ! command -v age >/dev/null 2>&1; then
            echo "[ERROR] BACKUP_AGE_RECIPIENT задан, но утилита age не найдена." >&2
            exit 1
        fi
        encrypted_tmp="${file_path}.age"
        TMP_AGE_FILES+=("${encrypted_tmp}")
        age -r "${BACKUP_AGE_RECIPIENT}" -o "${encrypted_tmp}" "${file_path}"
        chmod 600 "${encrypted_tmp}"
        upload_path="${encrypted_tmp}"
    fi
    aws "${AWS_ARGS[@]}" s3 cp --sse "${S3_SSE}" "${upload_path}" "${s3_target}"
    if [[ -n "${encrypted_tmp}" ]]; then
        rm -f "${encrypted_tmp}"
    fi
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

# Fail fast if uploads backup fails (never swallow errors)
backup_uploads "${UPLOADS_ARCHIVE}"

SIZE_HUMAN="$(du -h "${DUMP_FILE}" | awk '{print $1}')"
SHA_VALUE="$(awk '{print $1}' "${DUMP_FILE}.sha256")"
echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Локальный полный дамп создан: ${DUMP_FILE} (${SIZE_HUMAN}), SHA-256: ${SHA_VALUE}"

# Облачная копия (правило 3-2-1): выгружаем ДО ротации локальных копий
if [[ -n "${S3_BUCKET:-}" ]]; then
    S3_TARGET="s3://${S3_BUCKET}/stankevich/weekly/"
    if command -v aws >/dev/null 2>&1; then
        AWS_ARGS=()
        [[ -n "${S3_ENDPOINT:-}" ]] && AWS_ARGS+=(--endpoint-url "${S3_ENDPOINT}")
        upload_to_s3 "${DUMP_FILE}" "${S3_TARGET}"
        upload_to_s3 "${DUMP_FILE}.sha256" "${S3_TARGET}"
        upload_to_s3 "${UPLOADS_ARCHIVE}" "${S3_TARGET}"
        upload_to_s3 "${UPLOADS_ARCHIVE}.sha256" "${S3_TARGET}"
        echo "[$(date -u +"%Y-%m-%dT%H:%M:%SZ")] Облачная копия загружена в ${S3_TARGET} (SSE: ${S3_SSE})"
    else
        echo "[WARN] S3_BUCKET задан, но утилита aws CLI не найдена — облачная выгрузка пропущена."
    fi
else
    echo "[INFO] S3_BUCKET не задан — для облачной выгрузки (3-2-1) задайте S3_BUCKET в .env."
fi

# Ротация локальных копий старше RETENTION_DAYS выполняется строго ПОСЛЕ успешной выгрузки в S3
find "${WEEKLY_DIR}" -type f \( -name "*.dump" -o -name "*.tar.gz" -o -name "*.sha256" -o -name "*.age" \) -mtime +"${RETENTION_DAYS}" -delete || true
