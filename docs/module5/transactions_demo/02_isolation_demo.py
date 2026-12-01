#!/usr/bin/env python3
"""Демонстрация уровней изоляции Read Committed и Repeatable Read в двух параллельных сессиях psql."""

import os
import subprocess
import time

ENV = {**os.environ, "PGPASSWORD": os.environ.get("PGPASSWORD", "stankevich")}
BASE_CMD = ["psql", "-h", "localhost", "-U", "stankevich", "-d", "stankevich", "-X", "-q", "-t", "-A"]


class PsqlSession:
    def __init__(self, name: str):
        self.name = name
        self.proc = subprocess.Popen(
            BASE_CMD,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            env=ENV,
            bufsize=1,
        )

    def exec(self, sql: str) -> str:
        marker = f"__END_{self.name}__"
        self.proc.stdin.write(f"{sql}\nSELECT '{marker}';\n")
        self.proc.stdin.flush()
        lines = []
        while True:
            line = self.proc.stdout.readline()
            if not line:
                break
            stripped = line.strip()
            if stripped == marker:
                break
            if stripped:
                lines.append(stripped)
        return " | ".join(lines)

    def close(self):
        try:
            self.proc.stdin.write("\\q\n")
            self.proc.stdin.flush()
            self.proc.wait(timeout=3)
        except Exception:
            self.proc.kill()


def main():
    s1 = PsqlSession("S1")
    s2 = PsqlSession("S2")
    try:
        print("=== ЭКСПЕРИМЕНТ A: READ COMMITTED (неповторяющееся чтение) ===")
        s1.exec("UPDATE tx_demo.accounts SET balance = 7000.00 WHERE id = 1;")
        print("[Сессия 1] BEGIN TRANSACTION ISOLATION LEVEL READ COMMITTED;")
        s1.exec("BEGIN TRANSACTION ISOLATION LEVEL READ COMMITTED;")
        b1 = s1.exec("SELECT balance FROM tx_demo.accounts WHERE id = 1;")
        print(f"[Сессия 1] Первое чтение balance (id=1): {b1}")

        print("[Сессия 2] BEGIN; UPDATE tx_demo.accounts SET balance = 9500.00 WHERE id = 1; COMMIT;")
        s2.exec("BEGIN; UPDATE tx_demo.accounts SET balance = 9500.00 WHERE id = 1; COMMIT;")

        b2 = s1.exec("SELECT balance FROM tx_demo.accounts WHERE id = 1;")
        print(f"[Сессия 1] Повторное чтение в той же транзакции: {b2}  <-- ДРУГОЕ ЗНАЧЕНИЕ (Non-Repeatable Read)")
        s1.exec("COMMIT;")

        print("\n=== ЭКСПЕРИМЕНТ B: REPEATABLE READ (снимок MVCC защищает от неповторяющегося чтения) ===")
        s1.exec("UPDATE tx_demo.accounts SET balance = 7000.00 WHERE id = 1;")
        print("[Сессия 1] BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ;")
        s1.exec("BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ;")
        b3 = s1.exec("SELECT balance FROM tx_demo.accounts WHERE id = 1;")
        print(f"[Сессия 1] Первое чтение balance (id=1): {b3}")

        print("[Сессия 2] BEGIN; UPDATE tx_demo.accounts SET balance = 12000.00 WHERE id = 1; COMMIT;")
        s2.exec("BEGIN; UPDATE tx_demo.accounts SET balance = 12000.00 WHERE id = 1; COMMIT;")

        b4 = s1.exec("SELECT balance FROM tx_demo.accounts WHERE id = 1;")
        print(f"[Сессия 1] Повторное чтение в той же транзакции: {b4}  <-- СНИМОК СОХРАНЁН (Consistent Snapshot)")
        s1.exec("COMMIT;")
        b5 = s1.exec("SELECT balance FROM tx_demo.accounts WHERE id = 1;")
        print(f"[Сессия 1] Чтение после COMMIT: {b5}")
    finally:
        s1.close()
        s2.close()


if __name__ == "__main__":
    main()
