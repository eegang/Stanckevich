-- V005__version_and_idempotency.sql
-- Оптимистическая блокировка заявок (@Version) и персистентная идемпотентность POST /requests (NFR-07)

-- 1. Оптимистическая блокировка в repair_requests
ALTER TABLE repair_requests
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

COMMENT ON COLUMN repair_requests.version IS 'Версия строки для оптимистической блокировки (@Version)';

-- 2. Таблица ключей идемпотентности
CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    request_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_idempotency_user FOREIGN KEY (user_id)
        REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_idempotency_request FOREIGN KEY (request_id)
        REFERENCES repair_requests(id) ON DELETE CASCADE,
    CONSTRAINT uq_idempotency_user_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT chk_idempotency_key_non_empty CHECK (length(trim(idempotency_key)) > 0),
    CONSTRAINT chk_idempotency_timestamps CHECK (expires_at > created_at)
);

CREATE INDEX idx_idempotency_expires_at ON idempotency_keys(expires_at);
CREATE INDEX idx_idempotency_request_id ON idempotency_keys(request_id);

COMMENT ON TABLE idempotency_keys IS 'Ключи идемпотентности создания заявок (защита от дублирующих POST)';
COMMENT ON COLUMN idempotency_keys.id IS 'Уникальный идентификатор записи (UUID)';
COMMENT ON COLUMN idempotency_keys.user_id IS 'Пользователь, отправивший запрос (ссылка на users.id)';
COMMENT ON COLUMN idempotency_keys.idempotency_key IS 'Значение заголовка Idempotency-Key (до 128 символов)';
COMMENT ON COLUMN idempotency_keys.payload_hash IS 'SHA-256 хэш канонического тела запроса';
COMMENT ON COLUMN idempotency_keys.request_id IS 'Созданная заявка на ремонт (ссылка на repair_requests.id)';
COMMENT ON COLUMN idempotency_keys.created_at IS 'Время фиксации ключа (UTC)';
COMMENT ON COLUMN idempotency_keys.expires_at IS 'Время истечения срока действия ключа (UTC)';
