-- V006__token_version_and_user_audit.sql
-- Отзыв JWT-сессий через token_version и журнал аудита управления пользователями

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS token_version INTEGER NOT NULL DEFAULT 0;

COMMENT ON COLUMN users.token_version IS 'Версия токена сессии; инкрементируется при выходе, смене роли или блокировке';

CREATE TABLE IF NOT EXISTS user_audit_logs (
    id UUID PRIMARY KEY,
    target_user_id UUID NOT NULL,
    performed_by UUID NOT NULL,
    action VARCHAR(50) NOT NULL,
    old_value TEXT,
    new_value TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_user_audit_target FOREIGN KEY (target_user_id)
        REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_user_audit_performed_by FOREIGN KEY (performed_by)
        REFERENCES users(id) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_user_audit_target_created
    ON user_audit_logs(target_user_id, created_at DESC);

COMMENT ON TABLE user_audit_logs IS 'Журнал аудита создания и изменения учётных записей пользователей';
COMMENT ON COLUMN user_audit_logs.target_user_id IS 'Целевой пользователь, над которым выполнено действие';
COMMENT ON COLUMN user_audit_logs.performed_by IS 'Менеджер, выполнивший действие';
COMMENT ON COLUMN user_audit_logs.action IS 'Тип действия (user_created, user_updated)';
