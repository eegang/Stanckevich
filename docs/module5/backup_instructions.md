# Инструкция по резервному копированию и восстановлению БД «Stankevich»

Документ предназначен для администратора, который впервые сопровождает проект.

## 1. Параметры и стратегия (правило 3-2-1)

- **СУБД:** PostgreSQL 16 (`stankevich`).
- **Инструменты:** `pg_dump`, `pg_restore`, `shasum`, `aws` CLI (для S3-совместимого облака, например Yandex Object Storage).
- **Правило 3-2-1:**
  - **3 копии:** рабочая БД + локальный дамп (`./backups/`) + облачная копия (`s3://${S3_BUCKET}/stankevich/`).
  - **2 типа носителей:** локальный SSD сервера + объектное облачное хранилище S3.
  - **1 удалённая площадка:** S3-бакет вне локального сервера.
- **Обоснование выбора схемы копирования:** при текущем и прогнозируемом объёме БД «Stankevich» (до 5–10 ГБ) ежедневное снятие логического сжатого дампа в бинарном custom-формате (`pg_dump -Fc`) занимает секунды, не блокирует читателей и писателей (благодаря MVCC-снимку) и позволяет восстанавливать как всю БД, так и отдельные таблицы. Для высоконагруженного продакшена с требованием `RPO <= 15 мин` дополнительно включается архивирование WAL (`archive_mode = on`).

## 2. Целевые показатели RPO и RTO

| Метрика | Целевое значение | Обоснование |
| :--- | :--- | :--- |
| **RPO** (допустимая потеря данных) | **<= 24 часа** (ежедневный дамп)<br>**<= 15 минут** (при включении WAL-архива) | Для регламентного расписания с еженедельным полным и ежедневным дампом максимальная потеря при отказе диска — не более суток; при подключении `archive_command` снижается до 15 мин. |
| **RTO** (время восстановления) | **<= 5 минут** | Соответствует **NFR-04**: восстановление из custom-дампа на чистую БД занимает < 10 сек + 1–2 мин на запуск контейнеров `docker compose up -d`. |

## 3. Расписание (`crontab`) и места хранения

1. Скопируйте `.env.example` в `.env` и заполните `POSTGRES_*`, `BACKUP_LOCAL_DIR`, `S3_BUCKET`, `S3_ENDPOINT`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`.
2. Настройте расписание `crontab -e`:
   ```cron
   # Полная копия каждое воскресенье в 02:00 (хранение локально 28 дней)
   0 2 * * 0 cd /path/to/Stanckevich && ./scripts/backup_full.sh >> ./backups/backup_full.log 2>&1

   # Ежедневная копия в 02:30 (хранение локально 7 дней)
   30 2 * * 1-6 cd /path/to/Stanckevich && ./scripts/backup_daily.sh >> ./backups/backup_daily.log 2>&1

   # Еженедельная автоматическая проверка восстановления по понедельникам в 04:00
   0 4 * * 1 cd /path/to/Stanckevich && ./scripts/restore_verify.sh >> ./backups/restore_verify.log 2>&1
   ```
- **Локальное хранилище:** `./backups/weekly/` (4 недели) и `./backups/daily/` (7 дней).
- **Облачное хранилище:** `s3://${S3_BUCKET}/stankevich/weekly/` и `daily/`.

## 4. Пошаговая процедура восстановления при аварии

1. **Получите последний дамп и контрольную сумму** (локально или из S3):
   ```bash
   aws --endpoint-url "${S3_ENDPOINT}" s3 cp s3://${S3_BUCKET}/stankevich/weekly/<dump_file>.dump ./backups/
   aws --endpoint-url "${S3_ENDPOINT}" s3 cp s3://${S3_BUCKET}/stankevich/weekly/<dump_file>.dump.sha256 ./backups/
   shasum -a 256 -c ./backups/<dump_file>.dump.sha256
   ```
2. **Остановите бэкенд** (чтобы исключить активные соединения к БД):
   ```bash
   docker compose stop backend
   ```
3. **Пересоздайте чистую базу данных `stankevich`:**
   ```bash
   psql -h localhost -U postgres -c "DROP DATABASE IF EXISTS stankevich;"
   psql -h localhost -U postgres -c "CREATE DATABASE stankevich OWNER stankevich;"
   ```
4. **Восстановите данные из дампа:**
   ```bash
   pg_restore -h localhost -U stankevich -d stankevich --no-owner --role=stankevich ./backups/<dump_file>.dump
   ```
5. **Проверьте целостность и запустите сервис:**
   ```bash
   ./scripts/restore_verify.sh
   docker compose start backend
   curl -s http://localhost:8080/api/health
   ```
