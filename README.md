# Stankevich

## Описание проекта
**«Stankevich»** — информационная система для автоматизации учёта и управления станочным оборудованием предприятия, контроля его состояния, планирования технического обслуживания (ТО) и обработки заявок на ремонт.

Система позволяет операторам и ответственным за оборудование (клиентам) регистрировать заявки на обслуживание и ремонт станков с прикреплением фотофиксации неисправностей, менеджерам — распределять задачи, назначать исполнителей и контролировать загрузку, а техникам — проводить диагностику, обновлять статусы ремонта (`NEW`, `IN_PROGRESS`, `PAUSED`, `DONE`) и вести историю работ. Предусмотрены ролевая модель доступа, система уведомлений, внутренние и публичные комментарии, журнал аудита изменений и фильтрация заявок.

## Команда проекта
- **Голощапов Егор** — Backend-разработчик, Архитектор
- **Горшков Александр** — Frontend-разработчик, Руководитель проекта

## Трекер задач
- [YouGile — доска проекта «Stankevich»](https://ru.yougile.com/team/da5e671618d7/)

## Технологический стек
- **Backend:** Java, Spring Boot, Spring Security + JWT, Spring Data JPA, Maven, OpenAPI / Swagger UI
- **СУБД:** PostgreSQL
- **Frontend:** React.js, React Router, Axios, HTML5, CSS3
- **Инфраструктура:** Docker, Docker Compose

## Архитектура системы
Система построена по клиент-серверной архитектуре (**Модульный монолит + SPA**), развёртываемой в контейнерах Docker Compose:
1. **Web UI (Frontend SPA)** на базе React.js обеспечивает работу пользователей в браузере и взаимодействует с сервером по протоколу HTTPS через REST API.
2. **Backend API** на базе Spring Boot реализует бизнес-логику управления оборудованием и заявками, ролевую авторизацию (Spring Security + JWT), валидацию переходов статусов, журналирование аудита и рассылку уведомлений.
3. **База данных PostgreSQL** хранит нормализованную до 3НФ модель данных (пользователи, станочное оборудование, заявки на ТО и ремонт, комментарии, вложения, уведомления, аудит).

## Конфигурация и запуск проекта
- **Docker Compose (PostgreSQL 16 + Spring Boot + unprivileged Nginx):**
  ```bash
  docker compose up -d --build
  ```
  В Docker Compose порт backend `8080` и PostgreSQL `5432` закрыты снаружи (`db_internal` — `internal: true`; для локального доступа с хоста используйте `docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d`), а фронтенд по умолчанию привязан к `127.0.0.1:${FRONTEND_PORT:-5173}` (`FRONTEND_BIND_HOST`). За внешним TLS-терминатором доверенный прокси (`PROXY_TRUSTED=true`) сохраняет `X-Forwarded-Proto: https` и реальный клиентский IP через `real_ip_header X-Forwarded-For` (либо укажите `CORS_ALLOWED_ORIGINS=https://<prod-domain>` в `.env`). Проверка состояния сервиса: `GET http://localhost:5173/api/health` (`{"status":"ok","database":"connected"}`). Swagger UI отключён по умолчанию (включается только в `dev`-профиле или при `SPRINGDOC_ENABLED=true`).
- **Backend (Spring Boot, локальный запуск в режиме разработки на Java 21):**
  ```bash
  npm run dev:backend
  # или напрямую:
  SPRING_PROFILES_ACTIVE=dev ./backend/mvnw -f backend/pom.xml spring-boot:run
  ```
  Параметры подключения к PostgreSQL, JWT, rate limiting (`RATE_LIMIT_ENABLED`, `RATE_LIMIT_MAX_REQUESTS`, `RATE_LIMIT_WINDOW_SECONDS`) и бутстрапа менеджера задаются через переменные окружения (см. [`.env.example`](.env.example) и `backend/src/main/resources/application*.yml`).
  - В профиле **`dev`** (`SPRING_PROFILES_ACTIVE=dev`) `DevSeedRunner` идемпотентно создаёт демо-пользователей (`client@test.com`, `manager@test.com`, `tech1@test.com`, `tech2@test.com`, `client2@test.com`, пароль `Stankevich2026!`) и демонстрационные заявки.
  - В профиле **`prod`** (по умолчанию в Docker Compose) демо-аккаунты **не создаются**, а `JWT_SECRET` (минимум 32 байта) обязателен. Для первичной инициализации администратора задайте в `.env` переменные `BOOTSTRAP_MANAGER_EMAIL` и `BOOTSTRAP_MANAGER_PASSWORD` (`ProdBootstrapRunner` создаст первого активного `MANAGER`, если его ещё нет). Единая парольная политика (`@StrongPassword`): от **12 символов**, до **72 байт UTF-8**, верхний/нижний регистр и цифра, без пробелов по краям и словарных паролей. Управление пользователями, сброс пароля и просмотр журнала аудита доступны через `POST /api/users`, `PATCH /api/users/{id}`, `POST /api/users/{id}/reset-password`, `GET /api/users/audit` и экран `/manager/users`; смена собственного пароля — через `POST /api/auth/change-password`.
- **Тесты Backend (JUnit 5 + Testcontainers / PostgreSQL):**
  ```bash
  ./backend/mvnw -f backend/pom.xml test -Dtest='*Test,!*IntegrationTest,!*ApplicationTests' jacoco:report
  ./backend/mvnw -f backend/pom.xml verify
  ```
- **Тесты Frontend и покрытие (Vitest + v8):**
  ```bash
  npm run test:frontend
  npm run coverage:frontend
  ```
- **Контроль качества кода и статический анализ:**
  ```bash
  npm run format:check && npm run lint:frontend && npm run typecheck:tests
  npm run lint:backend && npm run analyze:backend
  ```
- **Автоматическая проверка перед коммитом (Git-хуки):**
  ```bash
  pre-commit install
  pre-commit run --all-files
  ```
- **Миграции БД (Flyway) и резервное копирование (PostgreSQL + вложения `uploads`):**
  ```bash
  npm run db:migrate          # накат миграций Flyway из backend/src/main/resources/db/migration/
  npm run db:info             # статус миграций (flyway_schema_history)
  npm run db:backup:full      # полное резервное копирование БД (pg_dump -Fc) и volume uploads (автоопределение, SSE AES256 / optional age)
  npm run db:restore:verify   # проверка восстановления БД и целостности архива вложений
  ```
- **API, OpenAPI и тестирование контракта (Модуль 6):**
  - Базовый URL API (через Nginx в Docker Compose): `http://localhost:5173/api` (при локальном `npm run dev:backend` — `http://localhost:8080/api`)
  - Mock-сервер по спецификации (Prism): `http://localhost:4010` (`npm run api:mock`)
  - Интерактивная документация Swagger UI: [`docs/api/index.html`](docs/api/index.html)
  - Аутентификация: **cookie-only JWT** (`__Host-stankevich_session` в HTTPS prod / `stankevich_session` в HTTP dev, `HttpOnly; SameSite=Strict` + HMAC-подписанный `XSRF-TOKEN` / `X-XSRF-TOKEN`, отзыв сессии через `POST /api/auth/logout` и `token_version`; `JWT_EXPIRATION_MINUTES=120`)
  ```bash
  npm run api:lint            # валидация docs/api/openapi.yaml через Redocly CLI
  npm run api:mock            # запуск контрактной mock-заглушки Prism на :4010
  npm run test:api            # прогон автотестов Bruno (tests/api) против :5173/api
  ```
  Пример входа (cookie-сессия), запроса списка заявок и выхода:
  ```bash
  curl -s -c /tmp/cookies.txt -X POST http://localhost:5173/api/auth/login \
    -H "Content-Type: application/json" \
    -d '{"email":"manager@test.com","password":"Stankevich2026!"}'
  curl -s -b /tmp/cookies.txt "http://localhost:5173/api/requests?page=1&limit=10"
  XSRF=$(awk '$6=="XSRF-TOKEN"{print $7}' /tmp/cookies.txt)
  curl -s -b /tmp/cookies.txt -X POST http://localhost:5173/api/auth/logout \
    -H "X-XSRF-TOKEN: $XSRF"
  ```
- **Frontend (React.js + Axios):** базовый URL сервера задаётся переменной окружения `VITE_API_URL` (по умолчанию относительный `"/api"`, проксируемый через Nginx); запуск в режиме разработки выполняется из `frontend/` командой `npm run dev`.

## Процесс командной разработки и релизы
- **Модель ветвления:** GitHub Flow с защищённой веткой `main`, взаимным код-ревью через Pull Request и коммитами по стандарту Conventional Commits — [`docs/branching_model.md`](docs/branching_model.md)
- **Схема процесса ветвления и релиза:** [`docs/git/branching_workflow.png`](docs/git/branching_workflow.png) (исходник: [`docs/git/branching_workflow.puml`](docs/git/branching_workflow.puml))
- **Актуальный учебный релиз:** `v0.1.0` — журнал изменений в [`CHANGELOG.md`](CHANGELOG.md) (копия: [`docs/changelog.md`](docs/changelog.md))
- **Ретроспектива релиза `v0.1.0`:** [`docs/retrospective.md`](docs/retrospective.md)

## Проектная документация (`/docs`)

### 1. Бизнес-процессы (BPMN / Swimlanes)
- Текущий процесс (As-Is): [`docs/bpmn/as_is.png`](docs/bpmn/as_is.png) (исходник: [`docs/bpmn/as_is.puml`](docs/bpmn/as_is.puml))
- Целевой процесс (To-Be): [`docs/bpmn/to_be.png`](docs/bpmn/to_be.png) (исходник: [`docs/bpmn/to_be.puml`](docs/bpmn/to_be.puml))

### 2. Требования к системе
- Функциональные требования: [`docs/requirements/functional.md`](docs/requirements/functional.md)
- Нефункциональные требования (NFR): [`docs/requirements/non_functional.md`](docs/requirements/non_functional.md)

### 3. Архитектура (C4 Model) и модель данных (3НФ)
- Контекстная диаграмма (C4 Level 1): [`docs/architecture/context_diagram.png`](docs/architecture/context_diagram.png) (исходник: [`docs/architecture/context_diagram.puml`](docs/architecture/context_diagram.puml))
- Диаграмма контейнеров и компонентов (C4 Level 2): [`docs/architecture/container_diagram.png`](docs/architecture/container_diagram.png) (исходник: [`docs/architecture/container_diagram.puml`](docs/architecture/container_diagram.puml))
- ER-диаграмма базы данных (3НФ): [`docs/data/er_diagram.png`](docs/data/er_diagram.png) (исходник: [`docs/data/er_diagram.puml`](docs/data/er_diagram.puml))

### 4. Журнал архитектурных решений (ADR)
- ADR-001 — Выбор архитектурного стиля (Модульный монолит + SPA): [`docs/adr/001_architecture_style.md`](docs/adr/001_architecture_style.md)
- ADR-002 — Выбор СУБД PostgreSQL и нормализация схемы до 3НФ: [`docs/adr/002_database_choice.md`](docs/adr/002_database_choice.md)
- ADR-003 — Миграция бэкенда с FastAPI на Spring Boot: [`docs/adr/003_spring_boot_migration.md`](docs/adr/003_spring_boot_migration.md)
- ADR-004 — Выбор способа сборки пользовательского интерфейса: [`docs/module7/adr/004_interface_approach.md`](docs/module7/adr/004_interface_approach.md)
- ADR-005 — Выбор стиля взаимодействия (REST, OpenAPI 3.0.3, RFC 9457): [`docs/adr/005_api_style.md`](docs/adr/005_api_style.md)
- ADR-006 — Выбор инструмента миграций БД (Flyway): [`docs/adr/006_migration_tool.md`](docs/adr/006_migration_tool.md)

### 5. Качество кода, тестирование и ИИ-ассистенты (Модуль 4)
- Настройка среды разработки и IDE: [`docs/module4/environment_setup.md`](docs/module4/environment_setup.md)
- Отчёт о линтинге, форматировании и статическом анализе: [`docs/module4/quality_report.md`](docs/module4/quality_report.md)
- Отчёт о тестировании и покрытии (JaCoCo и Vitest): [`docs/module4/test_coverage_report.md`](docs/module4/test_coverage_report.md)
- Применение ИИ-ассистентов и анализ рисков: [`docs/module4/ai_usage_and_risks.md`](docs/module4/ai_usage_and_risks.md)

### 6. База данных, миграции, транзакции и резервное копирование (Модуль 5)
- ADR-006 выбора инструмента миграций (Flyway): [`docs/adr/006_migration_tool.md`](docs/adr/006_migration_tool.md)
- Цепочка SQL-миграций (единый источник истины): [`backend/src/main/resources/db/migration/`](backend/src/main/resources/db/migration/) (конфигурация: [`flyway.conf`](flyway.conf))
- Словарь данных (таблицы, столбцы, перечисления, `COMMENT ON`): [`docs/module5/data-dictionary.md`](docs/module5/data-dictionary.md)
- Демонстрация транзакций и уровней изоляции: [`docs/module5/transactions_demo/README.md`](docs/module5/transactions_demo/README.md)
- Инструкция по резервному копированию и восстановлению (3-2-1, RPO/RTO): [`docs/module5/backup_instructions.md`](docs/module5/backup_instructions.md)
- Протокол проверки восстановления: [`docs/module5/backup_check.md`](docs/module5/backup_check.md)

### 7. Проектирование и реализация REST API (Модуль 6)
- ADR выбора стиля взаимодействия (REST, OpenAPI 3.0.3, RFC 9457): [`docs/adr/005_api_style.md`](docs/adr/005_api_style.md)
- Спецификация OpenAPI 3.0.3: [`docs/api/openapi.yaml`](docs/api/openapi.yaml) (Swagger UI: [`docs/api/index.html`](docs/api/index.html))
- Журнал изменений API: [`docs/api/changelog.md`](docs/api/changelog.md)
- Коллекция автотестов Bruno: [`tests/api/`](tests/api/)
- Отчёт о тестировании контракта и RBAC: [`docs/module6/api_test_report.md`](docs/module6/api_test_report.md)

### 8. Интерфейс (Модуль 7)
- **Способ сборки:** классическая разработка SPA на React 19 + TypeScript + Tailwind CSS (`frontend/src/`) поверх REST API — см. [`docs/module7/adr/004_interface_approach.md`](docs/module7/adr/004_interface_approach.md).
- **Перечень экранов (11 маршрутов):** `/login`, `/register`, `/client/dashboard`, `/client/requests`, `/client/requests/new`, `/client/requests/:id`, `/manager/dashboard` (с отчётом за период и CSV), `/manager/requests`, `/manager/users`, `/technician/dashboard`, `/technician/requests` — см. [`docs/module7/ui_spec.md`](docs/module7/ui_spec.md).
- **Адреса сред и порядок доступа:**
  - Frontend (Nginx / Vite dev): `http://localhost:5173` (`docker compose up -d --build` или `npm --prefix frontend run dev`)
  - Backend API (через Nginx proxy): `http://localhost:5173/api` (порт `8080` в Compose закрыт снаружи)
  - Mock-сервер OpenAPI (Prism): `http://localhost:4010` (`npm run api:mock`)
  - Тестовые учётные записи (только в профиле `dev`, через `DevSeedRunner`): `client@test.com` / `Stankevich2026!` (клиент), `manager@test.com` / `Stankevich2026!` (менеджер), `tech1@test.com` / `Stankevich2026!` (техник).
- **Документация и артефакты Модуля 7:**
  - UX-спецификация экранов и RFC 9457: [`docs/module7/ui_spec.md`](docs/module7/ui_spec.md)
  - Интерактивный HTML-прототип и протокол тестирования: [`docs/module7/prototype/index.html`](docs/module7/prototype/index.html), [`docs/module7/prototype/usability_testing_protocol.md`](docs/module7/prototype/usability_testing_protocol.md)
  - ADR 004 (сравнение способов сборки и план отката): [`docs/module7/adr/004_interface_approach.md`](docs/module7/adr/004_interface_approach.md)
  - Автоматизация бизнес-процессов и сквозной прогон: [`docs/module7/automation/README.md`](docs/module7/automation/README.md)

### 9. Контейнеризация и конвейер CI/CD (Модуль 8)
- **Быстрый запуск в Docker Compose:**
  ```bash
  cp .env.example .env       # задайте POSTGRES_PASSWORD, JWT_SECRET и BOOTSTRAP_MANAGER_* (для prod)
  docker compose up -d --build
  curl -s http://localhost:5173/api/health
  ```
  Подробная пошаговая инструкция: [`docs/module8/deployment_instruction.md`](docs/module8/deployment_instruction.md).
- **Конфигурационные файлы:** единый корневой multi-stage [`Dockerfile`](Dockerfile) для backend, [`frontend/Dockerfile`](frontend/Dockerfile), [`.dockerignore`](.dockerignore), [`docker-compose.yml`](docker-compose.yml), [`.env.example`](.env.example).
- **Конвейер CI/CD (GitHub Actions + GHCR):** [`.github/workflows/ci-cd.yml`](.github/workflows/ci-cd.yml) (`build` → `static-analysis` / `test` / `integration-test` → `docker-build` → `publish` в `ghcr.io/eegang/stanckevich-{backend,frontend}` только на `push` в `main`).
- **Паспорт инструментария и защита `main`:** [`docs/module8/ci_cd_passport.md`](docs/module8/ci_cd_passport.md).
