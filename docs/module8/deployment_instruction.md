# Инструкция по развёртыванию и проверке контейнеризованного приложения (Модуль 8)

Настоящая инструкция позволяет развернуть информационную систему «Stankevich» целиком из контейнеров на чистой машине без устных пояснений и ручной установки Java, Node.js или PostgreSQL.

---

## 1. Требования к окружению

- **Docker Engine** `24+` (или Docker Desktop / OrbStack / Podman с поддержкой `compose`)
- **Docker Compose v2** (`docker compose version`)
- **Git** и утилита `curl` (для проверки работоспособности)
- Свободный порт на хосте: `5173` (Nginx → SPA и прокси `/api/`). Порты backend `8080` и PostgreSQL `5432` **не публикуются наружу**: backend доступен только через Nginx, база находится в изолированной сети `db_internal`. Для локального доступа к `8080`/`5432` с хоста используйте `docker-compose.dev.yml`.

---

## 2. Настройка переменных окружения

1. Клонируйте репозиторий и перейдите в его корень:
   ```bash
   git clone https://github.com/eegang/Stanckevich.git
   cd Stanckevich
   ```
2. Скопируйте шаблон переменных окружения:
   ```bash
   cp .env.example .env
   ```
3. Откройте `.env` и задайте **собственные** значения для секретов (файл `.env` исключён из Git через `.gitignore` и никогда не попадает в репозиторий и Docker-образ):

| Переменная | Обязательна | Назначение |
| :--- | :---: | :--- |
| `POSTGRES_DB` | да | Имя базы данных PostgreSQL (по умолчанию `stankevich`) |
| `POSTGRES_USER` | да | Имя пользователя БД (по умолчанию `stankevich`) |
| `POSTGRES_PASSWORD` / `SPRING_DATASOURCE_PASSWORD` | **да** | Пароль пользователя БД (замените плейсхолдер `change_me_...` в обеих переменных) |
| `SPRING_PROFILES_ACTIVE` | нет | Профиль работы Spring Boot: `prod` (по умолчанию, без демо-аккаунтов) или `dev` (с демо-данными) |
| `FRONTEND_PORT` / `FRONTEND_BIND_HOST` | нет | Порт и адрес привязки Nginx/SPA на хосте (по умолчанию `5173` / `127.0.0.1`) |
| `JWT_SECRET` | **да** | Секретный ключ подписи JWT (минимум 32 байта; в `prod` запуск без него или с плейсхолдером завершается ошибкой) |
| `JWT_EXPIRATION_MINUTES` | нет | Срок действия JWT в минутах (по умолчанию `120`) |
| `JWT_COOKIE_SECURE` | нет | Атрибут `Secure` и префикс `__Host-` для cookie сессии (по умолчанию `true`; `false` — только для локального HTTP) |
| `CORS_ALLOWED_ORIGINS` | нет | Разрешённые источники CORS (при развёртывании за внешним TLS-терминатором укажите `https://<домен>`) |
| `BOOTSTRAP_MANAGER_EMAIL` / `BOOTSTRAP_MANAGER_PASSWORD` | нет | Первичный менеджер: `ProdBootstrapRunner` создаёт активного `MANAGER`, если в базе нет ни одного (пароль должен соответствовать политике `@StrongPassword`) |
| `SPRINGDOC_ENABLED` | нет | Включение Swagger UI / OpenAPI (по умолчанию `false`) |
| `WEBHOOK_URL` | нет | URL приёмника исходящих webhook-уведомлений (если пусто — отключены; в prod требуется HTTPS) |

Полный список переменных (rate limiting, резервное копирование, S3) — в [`.env.example`](../../.env.example).

---

## 3. Сборка и запуск сервисов

Из корня проекта выполните:
```bash
docker compose up -d --build
```

Docker Compose автоматически:
1. Запустит `postgres` (`postgres:16.8-alpine`) с именованным томом `pgdata` и дождётся готовности (`pg_isready`).
2. Соберёт и запустит `backend` из корневого multi-stage `Dockerfile` (`eclipse-temurin:21.0.6_7-jdk-alpine` → `jre-alpine`, пользователь `stankevich`), автоматически накатит миграции Flyway `V001`–`V007` и дождётся `healthcheck` на `/api/health`.
3. Соберёт статический SPA `frontend` (`node:22.14.0-alpine` → `nginx:1.27.4-alpine`) и проксирует `/api/` на `backend:8080`.

> **Локальный запуск без TLS.** В профиле по умолчанию `prod` cookie сессии помечается `Secure` и префиксом `__Host-`, что рассчитано на HTTPS. Для проверки на локальной машине по `http://localhost` задайте в `.env` `SPRING_PROFILES_ACTIVE=dev` — профиль `dev` выставляет `JWT_COOKIE_SECURE=false`, включает Swagger UI и создаёт демо-аккаунты. Подключиться к PostgreSQL с хоста можно через override-файл: `docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build` (порт `5432` публикуется только на `127.0.0.1`).

---

## 4. Проверка работоспособности

1. **Состояние контейнеров:**
   ```bash
   docker compose ps
   ```
   Все три сервиса (`postgres`, `backend`, `frontend`) должны быть в состоянии `Up` (`postgres` и `backend` — `(healthy)`).
2. **Проверка API и подключения к БД** (через Nginx, порт `8080` снаружи закрыт):
   ```bash
   curl -s http://localhost:5173/api/health
   ```
   Ожидаемый ответ: `{"database":"connected","status":"ok"}`.
3. **Проверка веб-интерфейса:**
   Откройте в браузере `http://localhost:5173` (или выполните `curl -s -o /dev/null -w "%{http_code}\n" http://localhost:5173/` → `200`).
4. **Вход в систему.**
   - В профиле `prod` демо-аккаунты **не создаются**. Задайте в `.env` переменные `BOOTSTRAP_MANAGER_EMAIL` и `BOOTSTRAP_MANAGER_PASSWORD` — при первом старте `ProdBootstrapRunner` создаст активного менеджера.
   - В профиле `dev` (`SPRING_PROFILES_ACTIVE=dev`) `DevSeedRunner` создаёт демо-пользователей с паролем `Stankevich2026!`:
     - клиент: `client@test.com`
     - менеджер: `manager@test.com`
     - техники: `tech1@test.com`, `tech2@test.com`

---

## 5. Проверка сохранности данных в томе `pgdata`

```bash
# 1. Создайте заявку через веб-интерфейс или POST /api/requests
# 2. Перезапустите контейнеры БЕЗ удаления томов (-v НЕ указывать!)
docker compose down
docker compose up -d
# 3. Убедитесь, что созданная заявка осталась в базе данных
curl -s http://localhost:5173/api/health
```

---

## 6. Остановка и полная очистка

```bash
docker compose down      # остановить контейнеры, сохранив данные в томах pgdata и uploads
docker compose down -v   # остановить контейнеры и удалить именованные тома (полный сброс БД)
```
