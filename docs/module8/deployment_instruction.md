# Инструкция по развёртыванию и проверке контейнеризованного приложения (Модуль 8)

Настоящая инструкция позволяет развернуть информационную систему «Stankevich» целиком из контейнеров на чистой машине без устных пояснений и ручной установки Java, Node.js или PostgreSQL.

---

## 1. Требования к окружению

- **Docker Engine** `24+` (или Docker Desktop / OrbStack / Podman с поддержкой `compose`)
- **Docker Compose v2** (`docker compose version`)
- **Git** и утилита `curl` (для проверки работоспособности)
- Свободные порты на хосте: `5173` (frontend), `8080` (backend API), `5432` (PostgreSQL; можно переопределить в `.env` через `POSTGRES_PORT`)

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
| `POSTGRES_PASSWORD` | **да** | Пароль пользователя БД (замените плейсхолдер `change_me_...`) |
| `POSTGRES_PORT` | нет | Внешний порт PostgreSQL на хосте (по умолчанию `5432`) |
| `SPRING_PROFILES_ACTIVE` | нет | Профиль работы Spring Boot (`prod` / `dev`) |
| `SERVER_PORT` | нет | Внешний порт backend API (по умолчанию `8080`) |
| `FRONTEND_PORT` | нет | Внешний порт Nginx/SPA (по умолчанию `5173`) |
| `JWT_SECRET` | **да** | Секретный ключ подписи JWT (минимум 32 символа) |
| `JWT_EXPIRATION_MINUTES` | нет | Срок действия JWT в минутах (по умолчанию `120`) |
| `CORS_ALLOWED_ORIGINS` | нет | Разрешённые источники CORS |
| `WEBHOOK_URL` | нет | URL приёмника исходящих webhook-уведомлений (если пусто — отключены) |

---

## 3. Сборка и запуск сервисов

Из корня проекта выполните:
```bash
docker compose up -d --build
```

Docker Compose автоматически:
1. Запустит `postgres` (`postgres:16.8-alpine`) с именованным томом `pgdata` и дождётся готовности (`pg_isready`).
2. Соберёт и запустит `backend` из корневого multi-stage `Dockerfile` (`eclipse-temurin:21.0.6_7-jdk-alpine` → `jre-alpine`, пользователь `stankevich`), автоматически накатит миграции Flyway `V001`–`V004` и дождётся `healthcheck` на `/api/health`.
3. Соберёт статический SPA `frontend` (`node:22.14.0-alpine` → `nginx:1.27.4-alpine`) и проксирует `/api/` на `backend:8080`.

---

## 4. Проверка работоспособности

1. **Состояние контейнеров:**
   ```bash
   docker compose ps
   ```
   Все три сервиса (`postgres`, `backend`, `frontend`) должны быть в состоянии `Up` (`postgres` и `backend` — `(healthy)`).
2. **Проверка API и подключения к БД:**
   ```bash
   curl -s http://localhost:8080/api/health
   ```
   Ожидаемый ответ: `{"database":"connected","status":"ok"}`.
3. **Проверка веб-интерфейса:**
   Откройте в браузере `http://localhost:5173` (или выполните `curl -s -o /dev/null -w "%{http_code}\n" http://localhost:5173/` → `200`).
   Тестовые учётные записи из миграции `V003`:
   - клиент: `client@test.com` / `password123`
   - менеджер: `manager@test.com` / `password123`

---

## 5. Проверка сохранности данных в томе `pgdata`

```bash
# 1. Создайте заявку через веб-интерфейс или POST /api/requests
# 2. Перезапустите контейнеры БЕЗ удаления томов (-v НЕ указывать!)
docker compose down
docker compose up -d
# 3. Убедитесь, что созданная заявка осталась в базе данных
curl -s http://localhost:8080/api/health
```

---

## 6. Остановка и полная очистка

```bash
docker compose down      # остановить контейнеры, сохранив данные в томах pgdata и uploads
docker compose down -v   # остановить контейнеры и удалить именованные тома (полный сброс БД)
```
