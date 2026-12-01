-- 01_transfer_experiments.sql
-- Демонстрация COMMIT, ROLLBACK и блокировки по CHECK в PostgreSQL

CREATE SCHEMA IF NOT EXISTS tx_demo;

DROP TABLE IF EXISTS tx_demo.accounts;
CREATE TABLE tx_demo.accounts (
    id SERIAL PRIMARY KEY,
    owner_name VARCHAR(100) NOT NULL,
    balance NUMERIC(12, 2) NOT NULL
        CONSTRAINT chk_accounts_balance_non_negative CHECK (balance >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO tx_demo.accounts (owner_name, balance)
VALUES
    ('Цех №1 (ООО ПромТех)', 10000.00),
    ('Сервисный центр СТОиР', 5000.00);

SELECT id, owner_name, balance FROM tx_demo.accounts ORDER BY id;

-- ОПЫТ 1: Успешный перевод 3000.00 с фиксацией COMMIT
BEGIN;
UPDATE tx_demo.accounts SET balance = balance - 3000.00, updated_at = NOW() WHERE id = 1;
UPDATE tx_demo.accounts SET balance = balance + 3000.00, updated_at = NOW() WHERE id = 2;
COMMIT;

SELECT id, owner_name, balance FROM tx_demo.accounts ORDER BY id;

-- ОПЫТ 2: Сбой посреди транзакции и откат ROLLBACK
BEGIN;
UPDATE tx_demo.accounts SET balance = balance - 2000.00, updated_at = NOW() WHERE id = 1;
-- Имитация сбоя до зачисления на второй счёт:
ROLLBACK;

SELECT id, owner_name, balance FROM tx_demo.accounts ORDER BY id;

-- ОПЫТ 3: Попытка перевода при нехватке средств (блокировка ограничением CHECK)
BEGIN;
UPDATE tx_demo.accounts SET balance = balance - 50000.00, updated_at = NOW() WHERE id = 1;
ROLLBACK;

SELECT id, owner_name, balance FROM tx_demo.accounts ORDER BY id;
