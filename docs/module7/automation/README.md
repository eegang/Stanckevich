# Автоматизация бизнес-процессов и сквозная проверка (Модуль 7)

## 1. Автоматизированные процессы

В рамках реализации интерфейса (классическая разработка React + TypeScript поверх Spring Boot REST API, см. [`ADR 004`](../adr/004_interface_approach.md)) автоматизированы 4 типовых бизнес-процесса:

1. **Подача заявки с защитой от дубликатов (`Idempotency-Key`):**
   - Клиент заполняет форму на экране `/client/requests/new`, фронтенд генерирует уникальный `Idempotency-Key` и отправляет его в заголовке `POST /requests`.
   - `IdempotencyService` фиксирует ключ в транзакции строго в `afterCommit`; повторный запрос с тем же ключом возвращает ранее созданную заявку без создания дубликатов и повторных уведомлений.
2. **Согласование по маршруту и назначение исполнителя (`POST /requests/{id}/assign`):**
   - Менеджер назначает техника из реестра `/manager/requests`. Заявка атомарно переводится в статус `in_progress`, в `audit_logs` пишется событие `assigned`, а техник получает уведомление в БД.
3. **Уведомления в БД и исходящий HTTP Webhook (`afterCommit`):**
   - При событиях `request_created`, `technician_assigned` и `status_changed` формируются внутренние уведомления (`NotificationService` → колокольчик `NotificationBell` в шапке UI) и отправляется JSON-уведомление на `WEBHOOK_URL` (`WebhookService`).
   - Отправка привязана к `TransactionSynchronizationManager` (`afterCommit`): при откате или ошибке (например, `400 Bad Request` при переводе в `paused` без комментария) ни внутренние уведомления, ни webhook не отправляются.
4. **Отчёт по заявкам за период и экспорт CSV (`GET /requests/report`):**
   - На панели менеджера `/manager/dashboard` реализован блок «Отчёт по заявкам за период» (`from`–`to`) с агрегированной сводкой по статусам, загрузкой техников и выгрузкой таблицы в CSV (`UTF-8 BOM`).

---

## 2. Результаты сквозного прогона (живой стенд)

Прогон выполнен против PostgreSQL 18.3, Spring Boot (`http://127.0.0.1:8080/api`, `WEBHOOK_URL=http://127.0.0.1:9090/webhook`) и Vite SPA (`http://127.0.0.1:5173`):

- **Идемпотентность `POST /requests`:** два запроса с ключом `m7-e2e-idem-20261216-001` вернули один и тот же UUID `701aec08-9072-49fc-8b7b-f7419cf14bb0`, доставлен ровно **1** webhook (`request_created`).
- **Маршрутизация:** `POST /requests/{id}/assign` → `200 OK`, `status=in_progress`, техник `Иванов Игорь`, доставлен webhook `technician_assigned`.
- **Негативный сценарий и смена статуса:** попытка `POST /requests/{id}/status` (`paused` с пустым комментарием) вернула `400 Bad Request` (`Pause comment is required`), доставлено **0** новых webhook; перевод в `done` вернул `200 OK`, доставлен webhook `status_changed`.
- **Отчёт за период:** `GET /requests/report` → `200 OK` (`total=5`, `new=1`, `in_progress=1`, `paused=1`, `done=2`).
- **Коллекция Bruno:** `16/16` запросов (`64/64` assertions) пройдены за `536 мс`.

---

## 3. Скриншоты сквозного сценария

- [`01_live_client_new_request.png`](screenshots/01_live_client_new_request.png) — форма подачи заявки клиентом (`/client/requests/new`)
- [`02_live_manager_dashboard_report.png`](screenshots/02_live_manager_dashboard_report.png) — панель менеджера и отчёт за период с выгрузкой CSV (`/manager/dashboard`)
- [`03_live_request_detail_notifications.png`](screenshots/03_live_request_detail_notifications.png) — карточка заявки и выпадающий список уведомлений (`/manager/requests/:id`)
- [`04_e2e_idempotency_webhook_report.png`](screenshots/04_e2e_idempotency_webhook_report.png) — протокол проверки идемпотентности, webhook `afterCommit`, отчёта и Bruno
