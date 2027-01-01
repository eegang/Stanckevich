# Журнал изменений API (Changelog)

Формат основан на принципах [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование контракта — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/).

## [2.0.0] — 2026-12-27

### Changed (BREAKING)

- **Аутентификация переведена на HttpOnly-cookie.** JWT более не возвращается в теле ответа и не принимается в заголовке `Authorization: Bearer`. Сессия устанавливается в cookie `stankevich_session` (в HTTPS/prod — `__Host-stankevich_session`; `HttpOnly; SameSite=Strict`). Ответы `POST /auth/login`, `POST /auth/register` и `GET /auth/me` содержат только объект пользователя (`UserDto`). См. [ADR-007](../adr/007_cookie_session_csrf.md).
- **Обязательная защита CSRF (double-submit cookie):** все изменяющие запросы (`POST`, `PUT`, `PATCH`, `DELETE`) должны содержать заголовок `X-XSRF-TOKEN` со значением cookie `XSRF-TOKEN`; дополнительно проверяется заголовок `Origin`. Схема `csrfToken` добавлена в `securitySchemes`.
- Единая парольная политика `@StrongPassword` (от 12 символов, до 72 байт UTF-8, минимум 3 класса символов, без словарных паролей) для регистрации, `POST /users`, `POST /users/{id}/reset-password` и `POST /auth/change-password`; BCrypt cost 12.
- Порт backend `8080` закрыт снаружи: базовый URL — `/api` через Nginx на `127.0.0.1:5173`.

### Added

- `POST /auth/logout` (`204`) — отзыв сессии через инкремент `token_version` и очистка cookie.
- `POST /auth/change-password` (`204`) — смена собственного пароля с отзывом остальных сессий.
- `POST /users/{id}/reset-password` (`204`), `GET /users/audit` — сброс пароля менеджером и журнал аудита учётных записей (`user_audit_logs`).
- `GET /requests/workload` — загрузка техников; параметры `client_id`, `assigned_to`, `unassigned` в `GET /requests`; `filter_id` / `filter_type` в `GET /requests/stats`.
- Колонка `version` (оптимистичная блокировка) в `UserDto` и схемах заявок; несовпадение версии возвращает `409`.
- Rate limiting на `/auth/*` и мутирующие запросы (`429`), исходящие webhook подписываются HMAC-SHA256 при заданном `WEBHOOK_SECRET`.

## [1.1.0] — 2026-12-16

### Added
- Заголовок `Idempotency-Key` в операции `POST /requests`: повторный вызов с тем же ключом возвращает ранее созданную заявку без создания дубликатов и повторных уведомлений.
- Конечная точка `GET /requests/report?from=...&to=...` (`PeriodReportDto`, `TechnicianWorkloadDto`) для формирования агрегированного отчёта по заявкам за период и выгрузки CSV в панели менеджера.
- Исходящие HTTP Webhook-уведомления (`WebhookService`, настраиваемый `WEBHOOK_URL`) при событиях `request_created`, `technician_assigned` и `status_changed`, выполняемые строго в `afterCommit` (при откате транзакции уведомления не отправляются).

## [1.0.0] — 2026-12-02

### Added
- Формализована спецификация **OpenAPI 3.0.3** в [`docs/api/openapi.yaml`](openapi.yaml) для всех 18 операций REST API сервиса учёта заявок на ремонт оборудования («Станкевич»):
  - `GET /health`
  - `POST /auth/login`, `POST /auth/register`, `GET /auth/me`
  - `GET /requests`, `POST /requests`, `GET /requests/{id}`, `PUT /requests/{id}`, `PATCH /requests/{id}`, `DELETE /requests/{id}`
  - `GET /requests/{id}/comments`, `POST /requests/{id}/comments`
  - `POST /requests/{id}/attachments`, `GET /attachments/{id}/download`, `DELETE /attachments/{id}`
  - `GET /users`, `POST /users`, `PATCH /users/{id}`
- Добавлены конечные точки полного жизненного цикла заявок:
  - `PUT /requests/{id}` (`200 OK`) — полное обновление карточки заявки с проверкой владельца/роли и записью в `audit_logs`;
  - `DELETE /requests/{id}` (`204 No Content`) — каскадное удаление заявки (доступно только роли `manager`).
- Опубликована локальная интерактивная документация Swagger UI в [`docs/api/index.html`](index.html), подключена валидация контракта через `@redocly/cli` (`npm run api:lint`) и контрактная mock-заглушка через `@stoplight/prism-cli` (`npm run api:mock`).
- Зафиксировано архитектурное решение о стиле API в [`docs/adr/005_api_style.md`](../adr/005_api_style.md).
- Добавлена коллекция автотестов Bruno [`tests/api/`](../../tests/api/) (16 запросов в 3 группах: `01-success`, `02-errors`, `03-auth-rbac`, 64 проверки).

### Changed
- Модель ошибок приведена к стандарту **RFC 9457 (Problem Details for HTTP APIs)**: все ошибки возвращают `Content-Type: application/problem+json` и JSON с полями `type`, `title`, `status`, `detail` (коды `400`, `401`, `403`, `404`, `409`, `413`, `422`, `500`).
- Время жизни JWT-токена по умолчанию сокращено до **120 минут** (2 часа) в `application.yml` и `.env.example` (`JWT_EXPIRATION_MINUTES=120`).
