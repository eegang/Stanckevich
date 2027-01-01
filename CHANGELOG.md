# Changelog

Все значимые изменения проекта «Stankevich» фиксируются в данном файле.
Формат основан на [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), а версионирование следует принципам [Semantic Versioning](https://semver.org/lang/ru/).

## [0.3.0] - 2026-12-27

Модули 5–8 (миграции и резервное копирование, контракт OpenAPI + Bruno, UI/UX, Docker и CI/CD) и комплексное усиление безопасности по итогам аудита и нескольких раундов код-ревью.

### Added

- **Контракт API 2.0.0** ([`docs/api/openapi.yaml`](docs/api/openapi.yaml), [`docs/api/changelog.md`](docs/api/changelog.md)): 33 операции, валидация Redocly, mock-сервер Prism, коллекция Bruno `tests/api/` (18 запросов: успешные сценарии, ошибки 400/404/422, auth/RBAC 401/403, logout, отозванная сессия).
- **Идемпотентность и отчётность:** заголовок `Idempotency-Key` для `POST /requests`, отчёт за период `GET /requests/report` с выгрузкой CSV, загрузка техников `GET /requests/workload`, исходящие webhook (`afterCommit`, HMAC-SHA256 при заданном `WEBHOOK_SECRET`).
- **Управление пользователями:** `POST /users`, `PATCH /users/{id}` (оптимистичная блокировка, защита последнего менеджера), `POST /users/{id}/reset-password`, журнал `user_audit_logs` (`GET /users/audit`), неизменяемый журнал удалений `system_audit_logs`.
- **Миграции `V005`–`V007`:** оптимистичная блокировка `repair_requests` и `users`, таблица `idempotency_keys`, `users.token_version`, триграммные GIN-индексы `pg_trgm`.
- **Frontend:** 11 экранов для ролей `client` / `manager` / `technician`, `StatusBadge` с иконками и `aria-label`, скелетоны загрузки, обработка ошибок RFC 9457 с переводом на русский, `NotificationBell`, CSV-отчёт менеджера.
- **Docker и CI/CD:** корневой multi-stage `Dockerfile`, `docker-compose.yml` из трёх контейнеров с hardening (`no-new-privileges`, `cap_drop: ALL`, `read_only`, лимиты памяти и PID), GitHub Actions `build → static-analysis / test / integration-test → docker-build → publish` (GHCR), Trivy.
- **Резервное копирование:** `scripts/backup_full.sh`, `backup_daily.sh`, `restore_verify.sh` (правило 3-2-1, RPO ≤ 24 ч, RTO ≤ 5 мин).

### Changed

- **Аутентификация — HttpOnly-cookie вместо `Authorization: Bearer`** ([ADR-007](docs/adr/007_cookie_session_csrf.md)): JWT в cookie `stankevich_session` (`__Host-` в prod), CSRF через `XSRF-TOKEN` / `X-XSRF-TOKEN`, отзыв сессий через `token_version`.
- Единая парольная политика `@StrongPassword`: от 12 символов, до 72 байт UTF-8, минимум 3 класса символов, без словарных паролей; BCrypt cost 12. Демо-аккаунты профиля `dev` используют пароль `Stankevich2026!`.
- Порт backend `8080` и PostgreSQL `5432` не публикуются наружу; SPA и API доступны через Nginx на `127.0.0.1:5173`. В профиле `prod` демо-аккаунты не создаются — первичный менеджер задаётся через `BOOTSTRAP_MANAGER_EMAIL` / `BOOTSTRAP_MANAGER_PASSWORD`.
- Rate limiting на `/auth/*` и мутирующие запросы API, проверка `Origin` в CSRF-фильтре, блокировка приватных IP и требование HTTPS для webhook.

### Security

- Исправлены замечания аудита P0–P3, S1–S14, H1–H5, M1–M6, L1–L4: cookie-only JWT, CSRF, CSP, закрытый порт `8080`, гонка в `GET /auth/me`, сохранение `X-Forwarded-Proto` за прокси, защита webhook от SSRF, усиление скриптов резервного копирования.

## [0.2.0] - 2026-12-01

Миграция серверной части ИС «Stankevich» с Python (FastAPI) на **Java 21 + Spring Boot 3.4.5**, нормализация схемы БД до 3НФ через Flyway и исправление замечаний по безопасности и бизнес-логике.

### Added
- **Backend (Spring Boot, `#STA-6`…`#STA-10`):**
  - Каркас Spring Boot 3.4.5 (Maven Wrapper, Java 21), конфигурация `application.yml`, глобальный обработчик ошибок `{"detail": "..."}` и `GET /api/health`.
  - Миграции Flyway `V1__init_schema.sql` (3НФ с таблицей `machines`) и `V2__seed_demo_users.sql` (4 демо-пользователя с BCrypt cost 10).
  - Stateless-аутентификация и RBAC через Spring Security + JWT HS256 (`/api/auth/register`, `/api/auth/login`, `/api/auth/me`).
  - Полный жизненный цикл заявок (`/api/requests`, `/stats`, `/{id}`, `PATCH`, `/assign`, `/status`), комментарии (`/comments`), загрузка и раздача вложений (`/upload`, `/attachments`, `/uploads/**`), журнал аудита (`/audit`), уведомления (`/notifications/**`) и пользователи (`/users/**`).
- **Тестирование и документация (`#STA-11`, `#STA-12`):**
  - Юнит-тесты (`StatusTransitionPolicyTest`, `AccessPolicyTest`, `StatusStatsDtoTest`) и интеграционные контрактные тесты (`ApiContractIntegrationTest`).
  - Multi-stage `backend/Dockerfile`, обновлённый `docker-compose.yml` (PostgreSQL 16 + Backend) и `docs/adr/003_spring_boot_migration.md`.
  - Актуализированная спецификация OpenAPI 3.0 (`docs/openapi.json`) и `springdoc-openapi` Swagger UI (`/api/swagger-ui.html`).

### Changed
- Базовый URL API во фронтенде (`frontend/src/shared/api/client.ts`, `frontend/vite.config.ts`) переведён с `http://localhost:8000` на `http://localhost:8080/api`.
- Обновлены корневые скрипты в `package.json` и инструкции запуска в `README.md`.

### Security & Fixed
- **P1:** `POST /api/auth/register` игнорирует переданное поле `role` и всегда назначает роль `client`.
- **P2:** `GET /api/users` возвращает `403` для клиентов, только свою запись для техников и полный список для менеджеров.
- **P3–P4:** `PATCH /api/requests/{id}` проверяет переходы через `StatusTransitionPolicy`, а `POST /api/requests/{id}/assign` запрещает назначение на заявки в статусе `done`.
- **P5:** `GET /api/requests` проверяет параметр `sort` по белому списку (`created_at`, `updated_at`, `status`, `machine_name`).
- **P6:** `POST /api/requests/{id}/upload` ограничивает размер файла (10 МБ) и MIME-тип (`image/jpeg`, `image/png`, `image/webp`, `application/pdf`).

### Removed
- Удалён устаревший прототип бэкенда на Python/FastAPI и PowerShell-скрипты `scripts/*.ps1`.

## [0.1.0] - 2026-11-29

Первый учебный функциональный релиз проекта «Stankevich», включающий базовую серверную и клиентскую инфраструктуру, проектную документацию и настроенный процесс командной разработки.

### Added
- **Backend (`#STA-4`):** реализован REST-эндпоинт проверки состояния сервиса `/api/health` с проверкой доступности БД PostgreSQL и базовой конфигурацией Spring Boot (`application.yml`).
- **Frontend (`#STA-5`):** настроен HTTP-клиент Axios с интерсептором JWT-авторизации, обработкой статуса `401 Unauthorized` и проверкой доступности Backend API.
- **Документация (`#STA-3`, `#STA-4`, `#STA-5`):**
  - Схемы бизнес-процессов `As-Is` и `To-Be` (`docs/bpmn/as_is.png`, `docs/bpmn/to_be.png`).
  - Архитектурные диаграммы C4 Model Level 1 и Level 2 (`docs/architecture/`).
  - Нормализованная до 3НФ ER-диаграмма БД (`docs/data/er_diagram.png`).
  - Спецификации функциональных и нефункциональных требований (`docs/requirements/`).
  - Журнал архитектурных решений ADR-001 и ADR-002 (`docs/adr/`).
  - Регламент ветвления GitHub Flow (`docs/branching_model.md`), схема командной работы (`docs/git/branching_workflow.png`) и ретроспектива релиза (`docs/retrospective.md`).

### Changed
- Актуализирован `README.md`: добавлены разделы конфигурации и запуска Backend/Frontend, а также ссылки на проектную документацию и релиз `v0.1.0`.

### Fixed
- Уточнён формат ответа эндпоинта `/api/health` (добавлено поле статуса подключения к базе данных) по результатам код-ревью PR #1 (`#STA-4`).
- Добавлен перехват ошибки `401` и очистка устаревшего JWT-токена в клиенте Axios по результатам код-ревью PR #2 (`#STA-5`).
