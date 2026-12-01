-- V002__add_constraints.sql
-- Именованные ограничения целостности: FOREIGN KEY (RESTRICT/CASCADE/SET NULL), UNIQUE и CHECK

-- 1. users: уникальность email, валидный формат email, допустимые роли и порядок дат
ALTER TABLE users
    ADD CONSTRAINT uq_users_email UNIQUE (email),
    ADD CONSTRAINT chk_users_role CHECK (role IN ('client', 'manager', 'technician')),
    ADD CONSTRAINT chk_users_email_format CHECK (
        length(trim(email)) > 3 AND position('@' IN email) > 1
    ),
    ADD CONSTRAINT chk_users_timestamps CHECK (updated_at >= created_at);

-- 2. machines: владелец RESTRICT, непустое название/тип, частичный UNIQUE (owner_id, serial_number)
ALTER TABLE machines
    ADD CONSTRAINT fk_machines_owner FOREIGN KEY (owner_id)
        REFERENCES users(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_machines_name_non_empty CHECK (
        length(trim(machine_name)) > 0 AND length(trim(machine_type)) > 0
    );

CREATE UNIQUE INDEX uq_machines_owner_serial
    ON machines(owner_id, serial_number)
    WHERE serial_number IS NOT NULL;

-- 3. repair_requests: клиент и станок RESTRICT, техник SET NULL, статусы и непустое описание
ALTER TABLE repair_requests
    ADD CONSTRAINT fk_requests_client FOREIGN KEY (client_id)
        REFERENCES users(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_requests_machine FOREIGN KEY (machine_id)
        REFERENCES machines(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_requests_assigned_to FOREIGN KEY (assigned_to)
        REFERENCES users(id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_requests_status CHECK (status IN ('new', 'in_progress', 'paused', 'done')),
    ADD CONSTRAINT chk_requests_description_non_empty CHECK (length(trim(description)) > 0),
    ADD CONSTRAINT chk_requests_timestamps CHECK (updated_at >= created_at);

-- 4. comments: подчинённая сущность (CASCADE от заявки), автор (RESTRICT), непустой текст
ALTER TABLE comments
    ADD CONSTRAINT fk_comments_request FOREIGN KEY (request_id)
        REFERENCES repair_requests(id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_comments_author FOREIGN KEY (author_id)
        REFERENCES users(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_comments_body_non_empty CHECK (length(trim(body)) > 0);

-- 5. attachments: подчинённая сущность (CASCADE от заявки), размер 1 байт..10 МБ, белый список MIME
ALTER TABLE attachments
    ADD CONSTRAINT fk_attachments_request FOREIGN KEY (request_id)
        REFERENCES repair_requests(id) ON DELETE CASCADE,
    ADD CONSTRAINT chk_attachments_file_size CHECK (file_size > 0 AND file_size <= 10485760),
    ADD CONSTRAINT chk_attachments_file_type CHECK (
        file_type IN ('image/jpeg', 'image/png', 'image/webp', 'application/pdf')
    );

-- 6. audit_logs: привязка к заявке (CASCADE), автор действия (RESTRICT), допустимые статусы
ALTER TABLE audit_logs
    ADD CONSTRAINT fk_audit_request FOREIGN KEY (request_id)
        REFERENCES repair_requests(id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_audit_performed_by FOREIGN KEY (performed_by)
        REFERENCES users(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_audit_old_status CHECK (
        old_status IS NULL OR old_status IN ('new', 'in_progress', 'paused', 'done')
    ),
    ADD CONSTRAINT chk_audit_new_status CHECK (
        new_status IS NULL OR new_status IN ('new', 'in_progress', 'paused', 'done')
    );

-- 7. notifications: пользователь (CASCADE), опциональная ссылка на заявку (SET NULL), типы событий
ALTER TABLE notifications
    ADD CONSTRAINT fk_notifications_user FOREIGN KEY (user_id)
        REFERENCES users(id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_notifications_request FOREIGN KEY (request_id)
        REFERENCES repair_requests(id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_notifications_type CHECK (
        type IN (
            'request_created',
            'technician_assigned',
            'status_changed',
            'comment_added',
            'system'
        )
    );
