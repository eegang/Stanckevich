-- V007__hardening_indexes_version_and_deletion_audit.sql
-- Оптимистическая блокировка users (@Version), аудит удалений (system_audit_logs) и индексы (H-1, M-3.4, P3)

-- 1. Оптимистическая блокировка пользователей (@Version)
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

COMMENT ON COLUMN users.version IS 'Версия строки для оптимистической блокировки (@Version)';

-- 2. Неизменяемый системный журнал удалений сущностей (например, repair_requests)
CREATE TABLE IF NOT EXISTS system_audit_logs (
    id UUID PRIMARY KEY,
    entity_type VARCHAR(50) NOT NULL,
    entity_id UUID NOT NULL,
    performed_by UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    action VARCHAR(50) NOT NULL,
    snapshot TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_system_audit_entity_created
    ON system_audit_logs(entity_type, entity_id, created_at DESC);

COMMENT ON TABLE system_audit_logs IS 'Неизменяемый журнал критичных операций и удалений сущностей';
COMMENT ON COLUMN system_audit_logs.id IS 'Уникальный идентификатор записи (UUID)';
COMMENT ON COLUMN system_audit_logs.entity_type IS 'Тип сущности (например, repair_request)';
COMMENT ON COLUMN system_audit_logs.entity_id IS 'Идентификатор удалённой/изменённой сущности (UUID)';
COMMENT ON COLUMN system_audit_logs.performed_by IS 'Пользователь, выполнивший операцию (ссылка на users.id)';
COMMENT ON COLUMN system_audit_logs.action IS 'Код операции (например, request_deleted)';
COMMENT ON COLUMN system_audit_logs.snapshot IS 'JSON-снимок сущности на момент операции';
COMMENT ON COLUMN system_audit_logs.created_at IS 'Время фиксации записи (UTC)';

-- 3. Недостающие индексы для уведомлений (M-3.4)
CREATE INDEX IF NOT EXISTS idx_notifications_user_created
    ON notifications(user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_notifications_request_id
    ON notifications(request_id);

-- 4. Триграммные GIN-индексы для LIKE '%...%' поиска по заявкам и станкам (M-3.4)
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_machines_name_trgm
    ON machines USING gin (lower(machine_name) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_machines_type_trgm
    ON machines USING gin (lower(machine_type) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_machines_serial_trgm
    ON machines USING gin (lower(coalesce(serial_number, '')) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_repair_requests_description_trgm
    ON repair_requests USING gin (lower(description) gin_trgm_ops);
