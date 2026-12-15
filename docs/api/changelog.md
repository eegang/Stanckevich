# Журнал изменений API (Changelog)

Формат основан на принципах [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование контракта — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/).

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
