# Словарь данных ИС «Stankevich» (PostgreSQL, 3НФ)

Все таблицы, столбцы и перечисления задокументированы в БД командами `COMMENT ON TABLE` и `COMMENT ON COLUMN` в миграциях [`V004__add_indexes_and_comments.sql`](../../backend/src/main/resources/db/migration/V004__add_indexes_and_comments.sql) (базовые таблицы), [`V005__version_and_idempotency.sql`](../../backend/src/main/resources/db/migration/V005__version_and_idempotency.sql), [`V006__token_version_and_user_audit.sql`](../../backend/src/main/resources/db/migration/V006__token_version_and_user_audit.sql) и [`V007__hardening_indexes_version_and_deletion_audit.sql`](../../backend/src/main/resources/db/migration/V007__hardening_indexes_version_and_deletion_audit.sql).

## 1. Описание таблиц и столбцов

| Таблица | Столбец | Тип данных | Описание | Ограничения |
| :--- | :--- | :--- | :--- | :--- |
| `users` | `id` | `UUID` | Уникальный идентификатор пользователя | `PRIMARY KEY`, `NOT NULL` |
| `users` | `email` | `VARCHAR(255)` | Корпоративный или личный email (логин) | `NOT NULL`, `UNIQUE (uq_users_email)`, `CHECK (chk_users_email_format)` |
| `users` | `password_hash` | `VARCHAR(255)` | Хэш пароля BCrypt (cost >= 10) | `NOT NULL` |
| `users` | `full_name` | `VARCHAR(150)` | ФИО пользователя | `NOT NULL` |
| `users` | `company_name` | `VARCHAR(150)` | Наименование организации-клиента | `NULL` |
| `users` | `phone` | `VARCHAR(30)` | Контактный телефон | `NULL` |
| `users` | `role` | `VARCHAR(20)` | Роль доступа в системе | `NOT NULL`, `CHECK (chk_users_role)` |
| `users` | `is_active` | `BOOLEAN` | Признак активной учётной записи | `NOT NULL`, `DEFAULT TRUE` |
| `users` | `created_at` | `TIMESTAMPTZ` | Дата и время регистрации (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `users` | `updated_at` | `TIMESTAMPTZ` | Дата и время обновления профиля (UTC) | `NOT NULL`, `DEFAULT NOW()`, `CHECK (updated_at >= created_at)` |
| `users` | `token_version` | `INTEGER` | Версия токена сессии; инкрементируется при выходе, смене роли или блокировке (отзыв cookie-сессий) | `NOT NULL`, `DEFAULT 0` |
| `users` | `version` | `BIGINT` | Версия строки для оптимистичной блокировки (`@Version`) | `NOT NULL`, `DEFAULT 0` |
| `machines` | `id` | `UUID` | Уникальный идентификатор станка | `PRIMARY KEY`, `NOT NULL` |
| `machines` | `owner_id` | `UUID` | Владелец оборудования | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `machines` | `serial_number` | `VARCHAR(100)` | Заводской серийный номер | `NULL`, `UNIQUE (owner_id, serial_number) WHERE serial_number IS NOT NULL` |
| `machines` | `machine_name` | `VARCHAR(150)` | Модель и наименование станка | `NOT NULL`, `CHECK (length(trim(machine_name)) > 0)` |
| `machines` | `machine_type` | `VARCHAR(100)` | Тип станочного оборудования | `NOT NULL`, `CHECK (length(trim(machine_type)) > 0)` |
| `machines` | `created_at` | `TIMESTAMPTZ` | Дата постановки на учёт (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `repair_requests` | `id` | `UUID` | Уникальный идентификатор заявки | `PRIMARY KEY`, `NOT NULL` |
| `repair_requests` | `client_id` | `UUID` | Автор заявки (клиент) | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `repair_requests` | `machine_id` | `UUID` | Обслуживаемый станок | `NOT NULL`, `FK → machines(id) ON DELETE RESTRICT` |
| `repair_requests` | `assigned_to` | `UUID` | Назначенный техник-исполнитель | `NULL`, `FK → users(id) ON DELETE SET NULL` |
| `repair_requests` | `contact_person` | `VARCHAR(150)` | Контактное лицо со стороны цеха | `NOT NULL` |
| `repair_requests` | `description` | `TEXT` | Описание неисправности или задачи ТО | `NOT NULL`, `CHECK (length(trim(description)) > 0)` |
| `repair_requests` | `status` | `VARCHAR(20)` | Текущий статус жизненного цикла | `NOT NULL`, `DEFAULT 'new'`, `CHECK (chk_requests_status)` |
| `repair_requests` | `internal_notes` | `TEXT` | Служебные заметки персонала ТОиР | `NULL` |
| `repair_requests` | `created_at` | `TIMESTAMPTZ` | Дата создания заявки (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `repair_requests` | `updated_at` | `TIMESTAMPTZ` | Дата последнего изменения (UTC) | `NOT NULL`, `DEFAULT NOW()`, `CHECK (updated_at >= created_at)` |
| `repair_requests` | `version` | `BIGINT` | Версия строки для оптимистичной блокировки (`@Version`); несовпадение в `PATCH`/`PUT` возвращает `409` | `NOT NULL`, `DEFAULT 0` |
| `comments` | `id` | `UUID` | Уникальный идентификатор комментария | `PRIMARY KEY`, `NOT NULL` |
| `comments` | `request_id` | `UUID` | Связанная заявка | `NOT NULL`, `FK → repair_requests(id) ON DELETE CASCADE` |
| `comments` | `author_id` | `UUID` | Автор комментария | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `comments` | `body` | `TEXT` | Текст комментария | `NOT NULL`, `CHECK (length(trim(body)) > 0)` |
| `comments` | `is_internal` | `BOOLEAN` | Флаг скрытого комментария (для ТОиР) | `NOT NULL`, `DEFAULT FALSE` |
| `comments` | `created_at` | `TIMESTAMPTZ` | Дата публикации (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `attachments` | `id` | `UUID` | Уникальный идентификатор вложения | `PRIMARY KEY`, `NOT NULL` |
| `attachments` | `request_id` | `UUID` | Заявка, к которой прикреплён файл | `NOT NULL`, `FK → repair_requests(id) ON DELETE CASCADE` |
| `attachments` | `file_name` | `VARCHAR(255)` | Исходное имя файла | `NOT NULL` |
| `attachments` | `file_type` | `VARCHAR(100)` | MIME-тип файла | `NOT NULL`, `CHECK (chk_attachments_file_type)` |
| `attachments` | `file_size` | `INTEGER` | Размер файла в байтах (1..10 МБ) | `NOT NULL`, `CHECK (file_size > 0 AND file_size <= 10485760)` |
| `attachments` | `url` | `VARCHAR(500)` | Относительный URL (`/uploads/...`) | `NOT NULL` |
| `attachments` | `created_at` | `TIMESTAMPTZ` | Дата загрузки файла (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `audit_logs` | `id` | `UUID` | Уникальный идентификатор записи аудита | `PRIMARY KEY`, `NOT NULL` |
| `audit_logs` | `request_id` | `UUID` | Заявка, над которой выполнено действие | `NOT NULL`, `FK → repair_requests(id) ON DELETE CASCADE` |
| `audit_logs` | `performed_by` | `UUID` | Пользователь, выполнивший операцию | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `audit_logs` | `action` | `VARCHAR(50)` | Код операции аудита | `NOT NULL` |
| `audit_logs` | `old_status` | `VARCHAR(20)` | Предыдущий статус заявки | `NULL`, `CHECK (chk_audit_old_status)` |
| `audit_logs` | `new_status` | `VARCHAR(20)` | Новый статус заявки | `NULL`, `CHECK (chk_audit_new_status)` |
| `audit_logs` | `old_value` | `TEXT` | JSON-снимок полей до изменения | `NULL` |
| `audit_logs` | `new_value` | `TEXT` | JSON-снимок полей после изменения | `NULL` |
| `audit_logs` | `comment` | `TEXT` | Пояснение (например, причина паузы) | `NULL` |
| `audit_logs` | `created_at` | `TIMESTAMPTZ` | Время фиксации события (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `notifications` | `id` | `UUID` | Уникальный идентификатор уведомления | `PRIMARY KEY`, `NOT NULL` |
| `notifications` | `user_id` | `UUID` | Получатель уведомления | `NOT NULL`, `FK → users(id) ON DELETE CASCADE` |
| `notifications` | `request_id` | `UUID` | Связанная заявка | `NULL`, `FK → repair_requests(id) ON DELETE SET NULL` |
| `notifications` | `type` | `VARCHAR(30)` | Тип уведомления | `NOT NULL`, `CHECK (chk_notifications_type)` |
| `notifications` | `title` | `VARCHAR(200)` | Заголовок уведомления | `NOT NULL` |
| `notifications` | `message` | `TEXT` | Текст уведомления | `NOT NULL` |
| `notifications` | `is_read` | `BOOLEAN` | Признак прочтения | `NOT NULL`, `DEFAULT FALSE` |
| `notifications` | `created_at` | `TIMESTAMPTZ` | Дата формирования (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `idempotency_keys` | `id` | `UUID` | Уникальный идентификатор записи | `PRIMARY KEY`, `NOT NULL` |
| `idempotency_keys` | `user_id` | `UUID` | Пользователь, отправивший запрос | `NOT NULL`, `FK → users(id) ON DELETE CASCADE`, `UNIQUE (user_id, idempotency_key)` |
| `idempotency_keys` | `idempotency_key` | `VARCHAR(128)` | Значение заголовка `Idempotency-Key` | `NOT NULL`, `CHECK (length(trim(idempotency_key)) > 0)` |
| `idempotency_keys` | `payload_hash` | `VARCHAR(64)` | SHA-256 хэш канонического тела запроса | `NOT NULL` |
| `idempotency_keys` | `request_id` | `UUID` | Созданная заявка на ремонт | `NOT NULL`, `FK → repair_requests(id) ON DELETE CASCADE` |
| `idempotency_keys` | `created_at` | `TIMESTAMPTZ` | Время фиксации ключа (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `idempotency_keys` | `expires_at` | `TIMESTAMPTZ` | Время истечения срока действия ключа (UTC) | `NOT NULL`, `CHECK (expires_at > created_at)` |
| `user_audit_logs` | `id` | `UUID` | Уникальный идентификатор записи аудита | `PRIMARY KEY`, `NOT NULL` |
| `user_audit_logs` | `target_user_id` | `UUID` | Пользователь, над которым выполнено действие | `NOT NULL`, `FK → users(id) ON DELETE CASCADE` |
| `user_audit_logs` | `performed_by` | `UUID` | Менеджер, выполнивший действие | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `user_audit_logs` | `action` | `VARCHAR(50)` | Код действия (`user_created`, `user_updated`, `password_reset`) | `NOT NULL` |
| `user_audit_logs` | `old_value` | `TEXT` | JSON-снимок полей до изменения | `NULL` |
| `user_audit_logs` | `new_value` | `TEXT` | JSON-снимок полей после изменения | `NULL` |
| `user_audit_logs` | `created_at` | `TIMESTAMPTZ` | Время фиксации события (UTC) | `NOT NULL`, `DEFAULT NOW()` |
| `system_audit_logs` | `id` | `UUID` | Уникальный идентификатор записи | `PRIMARY KEY`, `NOT NULL` |
| `system_audit_logs` | `entity_type` | `VARCHAR(50)` | Тип сущности (например, `repair_request`) | `NOT NULL` |
| `system_audit_logs` | `entity_id` | `UUID` | Идентификатор удалённой/изменённой сущности | `NOT NULL` |
| `system_audit_logs` | `performed_by` | `UUID` | Пользователь, выполнивший операцию | `NOT NULL`, `FK → users(id) ON DELETE RESTRICT` |
| `system_audit_logs` | `action` | `VARCHAR(50)` | Код операции (`request_deleted`) | `NOT NULL` |
| `system_audit_logs` | `snapshot` | `TEXT` | JSON-снимок сущности на момент операции | `NULL` |
| `system_audit_logs` | `created_at` | `TIMESTAMPTZ` | Время фиксации записи (UTC) | `NOT NULL`, `DEFAULT NOW()` |

## 2. Расшифровка перечислений

- **`users.role`**:
  - `client` — оператор / ответственный за оборудование (создаёт заявки, просматривает свои заявки);
  - `manager` — диспетчер службы ТОиР (видит все заявки, назначает техников, ведёт справочник пользователей);
  - `technician` — инженер по ремонту (выполняет назначенные заявки, меняет статусы, пишет внутренние заметки).
- **`repair_requests.status`** (и `audit_logs.old_status` / `new_status`):
  - `new` — новая заявка, ожидает назначения техника;
  - `in_progress` — заявка принята и находится в работе;
  - `paused` — работы приостановлены (например, ожидание запчастей, требуется обязательный комментарий);
  - `done` — ремонт или ТО завершены (финальный статус).
- **`notifications.type`**:
  - `request_created` — создана новая заявка;
  - `technician_assigned` — техник назначен на заявку;
  - `status_changed` — изменён статус заявки;
  - `comment_added` — добавлен публичный комментарий;
  - `system` — системное уведомление.
- **`audit_logs.action`**:
  - `assigned` — назначение техника;
  - `status_change` — перевод статуса по машине состояний;
  - `request_updated` — частичное обновление полей (`PATCH`);
  - `comment_added` — добавление комментария;
  - `attachment_uploaded` — загрузка вложения.
- **`system_audit_logs.action`** (неизменяемый журнал удалений, миграция `V007`):
  - `request_deleted` — удаление заявки (`entity_type = repair_request`, в `snapshot` сохраняется копия карточки).
- **`user_audit_logs.action`** (аудит управления учётными записями, миграция `V006`):
  - `user_created` — создание пользователя менеджером (`POST /users`);
  - `user_updated` — изменение ФИО, компании, телефона, роли или активности (`PATCH /users/{id}`);
  - `password_reset` — сброс пароля менеджером (`POST /users/{id}/reset-password`).

![Комментарии к таблицам и столбцам в PostgreSQL](screenshots/02_db_comments_and_indexes.png)
