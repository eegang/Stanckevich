# Отчёт о тестировании и валидации REST API (Модуль 6)

**Проект:** Информационная система учёта и управления заявками на ремонт оборудования «Станкевич»
**Спецификация:** [`docs/api/openapi.yaml`](../api/openapi.yaml) (OpenAPI 3.0.3)
**ADR:** [`docs/adr/005_api_style.md`](../adr/005_api_style.md)
**Коллекция тестов:** [`tests/api/`](../../tests/api/) (Bruno CLI `@usebruno/cli`)

---

## 1. Валидация спецификации и mock-сервер

1. **Статическая проверка контракта (`npx redocly lint docs/api/openapi.yaml`):**
   - Код возврата: `0` (`Woohoo! Your API description is valid.`).
   - Ошибок: `0`, предупреждений: `3` (`no-server-example.com` для локальных URL `localhost:8080` и `localhost:4010`, а также `operation-4xx-response` для `GET /health`).
2. **Контрактная заглушка (`npx prism mock docs/api/openapi.yaml -p 4010`):**
   - Проверены ответы `GET /health` (`200 OK`, `{"status":"ok","database":"connected"}`) и `GET /requests` с заголовком `Authorization: Bearer ...` (`200 OK`, сгенерированная схема `PaginatedRequests`).
3. **Swagger UI (`docs/api/index.html`):**
   - Отображает все 5 тегов (`Health`, `Auth`, `Requests`, `Attachments`, `Users`) и схемы компонентов из `openapi.yaml`.

---

## 2. Результаты прогона коллекции Bruno (`npm run test:api`)

Прогон выполнен против работающего сервера Spring Boot (`http://127.0.0.1:8080/api`) и PostgreSQL 18.3 (схему и тестовых пользователей `client@test.com` и `manager@test.com` накатили миграции Flyway `V001`–`V004`).

| Показатель | Значение |
| :--- | :--- |
| Всего запросов | 16 |
| Успешных запросов | 16 (100%) |
| Проверок (Assertions) | 64 / 64 |
| Общее время выполнения | 654 ms |

### Состав и результаты по группам

| Группа | Запрос | Ожидаемый код | Статус |
| :--- | :--- | :---: | :---: |
| `01-success` | `01-health` (`GET /health`) | `200` | PASS (11 ms) |
| `01-success` | `02-login-manager` (`POST /auth/login`) | `200` | PASS (154 ms) |
| `01-success` | `03-login-client` (`POST /auth/login`) | `200` | PASS (70 ms) |
| `01-success` | `04-create-request` (`POST /requests`) | `201` | PASS (48 ms) |
| `01-success` | `05-get-request-by-id` (`GET /requests/{id}`) | `200` | PASS (23 ms) |
| `01-success` | `06-list-filter-requests` (`GET /requests?page=1&limit=10`) | `200` | PASS (14 ms) |
| `01-success` | `07-replace-request-put` (`PUT /requests/{id}`) | `200` | PASS (16 ms) |
| `01-success` | `08-patch-request` (`PATCH /requests/{id}`) | `200` | PASS (11 ms) |
| `01-success` | `09-delete-request` (`DELETE /requests/{id}`) | `204` | PASS (8 ms) |
| `02-errors` | `01-bad-request-400` (`GET /requests?sort=invalid_field`) | `400` | PASS (6 ms) |
| `02-errors` | `02-not-found-404` (`GET /requests/00000000-...`) | `404` | PASS (5 ms) |
| `02-errors` | `03-validation-422` (`POST /requests` с пустым телом) | `422` | PASS (5 ms) |
| `03-auth-rbac` | `01-unauthorized-no-token-401` (`GET /requests` без токена) | `401` | PASS (3 ms) |
| `03-auth-rbac` | `02-unauthorized-bad-token-401` (`GET /requests` с невалидным токеном) | `401` | PASS (3 ms) |
| `03-auth-rbac` | `03-forbidden-client-users-403` (`GET /users` под ролью `client`) | `403` | PASS (4 ms) |
| `03-auth-rbac` | `04-forbidden-client-delete-403` (`DELETE /requests/{id}` под ролью `client`) | `403` | PASS (3 ms) |

---

## 3. Проверка модели ошибок RFC 9457 и защиты конечных точек (`curl -i`)

- Запрос `GET http://127.0.0.1:8080/api/requests` без заголовка `Authorization` возвращает `HTTP/1.1 401`, `Content-Type: application/problem+json;charset=UTF-8` и тело:
  `{"type":"https://stankevich.sfu.ru/problems/unauthorized","title":"Unauthorized","status":401,"detail":"Invalid token"}`
- Запрос `GET http://127.0.0.1:8080/api/users` с JWT роли `client` возвращает `HTTP/1.1 403`, `Content-Type: application/problem+json` и тело:
  `{"type":"https://stankevich.sfu.ru/problems/forbidden","title":"Forbidden","status":403,"detail":"Access denied"}`

---

## 4. Скриншоты верификации

- [`01_swagger_ui.png`](screenshots/01_swagger_ui.png) — интерфейс Swagger UI (`docs/api/index.html`)
- [`02_redocly_and_prism_mock.png`](screenshots/02_redocly_and_prism_mock.png) — валидация `redocly lint` и ответы mock-сервера Prism
- [`03_bruno_test_results.png`](screenshots/03_bruno_test_results.png) — прогон 16 тестов Bruno (64/64 assertions)
- [`04_auth_401_403_rfc9457.png`](screenshots/04_auth_401_403_rfc9457.png) — проверка 401/403 и RFC 9457 через `curl -i`
