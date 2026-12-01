-- V004__add_indexes_and_comments.sql
-- Целевые индексы под реальные запросы и документирование словаря данных (COMMENT ON)

-- Индексы под реальные запросы приложения
CREATE INDEX idx_machines_owner_id ON machines(owner_id);

CREATE INDEX idx_repair_requests_status ON repair_requests(status);
CREATE INDEX idx_repair_requests_client_id ON repair_requests(client_id);
CREATE INDEX idx_repair_requests_assigned_to ON repair_requests(assigned_to);
CREATE INDEX idx_repair_requests_machine_id ON repair_requests(machine_id);
CREATE INDEX idx_repair_requests_created_at ON repair_requests(created_at DESC);

CREATE INDEX idx_comments_request_created ON comments(request_id, created_at ASC);
CREATE INDEX idx_attachments_request_created ON attachments(request_id, created_at ASC);
CREATE INDEX idx_audit_logs_request_created ON audit_logs(request_id, created_at DESC);
CREATE INDEX idx_notifications_user_unread ON notifications(user_id, is_read, created_at DESC);

-- Комментарии к таблицам и столбцам (словарь данных в метаданных PostgreSQL)
COMMENT ON TABLE users IS 'Пользователи системы (клиенты, менеджеры, техники ТОиР)';
COMMENT ON COLUMN users.id IS 'Уникальный идентификатор пользователя (UUID)';
COMMENT ON COLUMN users.email IS 'Корпоративный или личный email (логин), уникальный';
COMMENT ON COLUMN users.password_hash IS 'Хэш пароля BCrypt (cost >= 10)';
COMMENT ON COLUMN users.full_name IS 'ФИО пользователя';
COMMENT ON COLUMN users.company_name IS 'Наименование организации-клиента';
COMMENT ON COLUMN users.phone IS 'Контактный телефон';
COMMENT ON COLUMN users.role IS 'Роль доступа: client, manager, technician';
COMMENT ON COLUMN users.is_active IS 'Признак активной учётной записи';
COMMENT ON COLUMN users.created_at IS 'Дата и время регистрации (UTC)';
COMMENT ON COLUMN users.updated_at IS 'Дата и время последнего обновления профиля (UTC)';

COMMENT ON TABLE machines IS 'Справочник станочного оборудования предприятий';
COMMENT ON COLUMN machines.id IS 'Уникальный идентификатор станка (UUID)';
COMMENT ON COLUMN machines.owner_id IS 'Владелец оборудования (ссылка на users.id)';
COMMENT ON COLUMN machines.serial_number IS 'Заводской серийный номер (уникален в пределах владельца)';
COMMENT ON COLUMN machines.machine_name IS 'Модель и наименование станка';
COMMENT ON COLUMN machines.machine_type IS 'Тип станочного оборудования';
COMMENT ON COLUMN machines.created_at IS 'Дата постановки станка на учёт (UTC)';

COMMENT ON TABLE repair_requests IS 'Заявки на техническое обслуживание и ремонт станков';
COMMENT ON COLUMN repair_requests.id IS 'Уникальный идентификатор заявки (UUID)';
COMMENT ON COLUMN repair_requests.client_id IS 'Автор заявки (ссылка на users.id)';
COMMENT ON COLUMN repair_requests.machine_id IS 'Обслуживаемый станок (ссылка на machines.id)';
COMMENT ON COLUMN repair_requests.assigned_to IS 'Назначенный техник-исполнитель (ссылка на users.id)';
COMMENT ON COLUMN repair_requests.contact_person IS 'Контактное лицо со стороны цеха/клиента';
COMMENT ON COLUMN repair_requests.description IS 'Подробное описание неисправности или задачи ТО';
COMMENT ON COLUMN repair_requests.status IS 'Статус заявки: new, in_progress, paused, done';
COMMENT ON COLUMN repair_requests.internal_notes IS 'Внутренние заметки менеджеров и техников';
COMMENT ON COLUMN repair_requests.created_at IS 'Дата создания заявки (UTC)';
COMMENT ON COLUMN repair_requests.updated_at IS 'Дата последнего изменения заявки (UTC)';

COMMENT ON TABLE comments IS 'Комментарии и обсуждения в карточке заявки';
COMMENT ON COLUMN comments.id IS 'Уникальный идентификатор комментария (UUID)';
COMMENT ON COLUMN comments.request_id IS 'Заявка, к которой относится комментарий';
COMMENT ON COLUMN comments.author_id IS 'Автор комментария (ссылка на users.id)';
COMMENT ON COLUMN comments.body IS 'Текст комментария';
COMMENT ON COLUMN comments.is_internal IS 'Флаг внутреннего комментария (скрыт от клиента)';
COMMENT ON COLUMN comments.created_at IS 'Дата публикации комментария (UTC)';

COMMENT ON TABLE attachments IS 'Метаданные загруженных фотографий и документов к заявкам';
COMMENT ON COLUMN attachments.id IS 'Уникальный идентификатор вложения (UUID)';
COMMENT ON COLUMN attachments.request_id IS 'Заявка, к которой прикреплён файл';
COMMENT ON COLUMN attachments.file_name IS 'Исходное имя загруженного файла';
COMMENT ON COLUMN attachments.file_type IS 'MIME-тип файла (image/jpeg, image/png, image/webp, application/pdf)';
COMMENT ON COLUMN attachments.file_size IS 'Размер файла в байтах (от 1 до 10485760)';
COMMENT ON COLUMN attachments.url IS 'Относительный URL доступа к файлу (/uploads/...)';
COMMENT ON COLUMN attachments.created_at IS 'Дата загрузки файла (UTC)';

COMMENT ON TABLE audit_logs IS 'Неизменяемый журнал аудита операций по заявкам';
COMMENT ON COLUMN audit_logs.id IS 'Уникальный идентификатор записи аудита (UUID)';
COMMENT ON COLUMN audit_logs.request_id IS 'Заявка, над которой выполнено действие';
COMMENT ON COLUMN audit_logs.performed_by IS 'Пользователь, выполнивший действие';
COMMENT ON COLUMN audit_logs.action IS 'Код операции (assigned, status_change, request_updated, comment_added, attachment_uploaded)';
COMMENT ON COLUMN audit_logs.old_status IS 'Предыдущий статус заявки (при смене статуса)';
COMMENT ON COLUMN audit_logs.new_status IS 'Новый статус заявки (при смене статуса)';
COMMENT ON COLUMN audit_logs.old_value IS 'JSON-снимок изменённых полей до операции';
COMMENT ON COLUMN audit_logs.new_value IS 'JSON-снимок изменённых полей после операции';
COMMENT ON COLUMN audit_logs.comment IS 'Пояснение к операции (например, причина паузы)';
COMMENT ON COLUMN audit_logs.created_at IS 'Время фиксации события аудита (UTC)';

COMMENT ON TABLE notifications IS 'Уведомления пользователей о событиях по заявкам';
COMMENT ON COLUMN notifications.id IS 'Уникальный идентификатор уведомления (UUID)';
COMMENT ON COLUMN notifications.user_id IS 'Получатель уведомления (ссылка на users.id)';
COMMENT ON COLUMN notifications.request_id IS 'Связанная заявка (NULL при удалении заявки)';
COMMENT ON COLUMN notifications.type IS 'Тип уведомления: request_created, technician_assigned, status_changed, comment_added, system';
COMMENT ON COLUMN notifications.title IS 'Заголовок уведомления';
COMMENT ON COLUMN notifications.message IS 'Текст уведомления';
COMMENT ON COLUMN notifications.is_read IS 'Признак прочтения уведомления';
COMMENT ON COLUMN notifications.created_at IS 'Дата формирования уведомления (UTC)';
