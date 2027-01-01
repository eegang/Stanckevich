# Паспорт инструментария CI/CD (Модуль 8)

## 1. Выбор инструмента автоматизации

Для проекта «Stankevich» (публичный репозиторий `eegang/Stanckevich` на GitHub) выбран инструмент **GitHub Actions** (файл конфигурации [`.github/workflows/ci-cd.yml`](../../.github/workflows/ci-cd.yml)) и реестр контейнеров **GitHub Container Registry (GHCR)** (`ghcr.io/eegang/stanckevich`).

| Критерий | **GitHub Actions + GHCR** | GitLab CI | Jenkins |
| :--- | :--- | :--- | :--- |
| Размещение репозитория | Нативная интеграция с GitHub | Требует зеркалирования/переезда | Требует внешнего сервера и вебхуков |
| Инфраструктура | Бесплатные cloud-раннеры `ubuntu-latest` | Нужен GitLab Runner или переезд | Нужен выделенный сервер и обслуживание |
| Хранилище секретов | Встроенное (`GITHUB_TOKEN` + Secrets) | GitLab CI/CD Variables | Jenkins Credentials |
| Статус в PR | Нативные Check Runs и Branch Protection | Только в GitLab MR | Требует плагины интеграции |

---

## 2. Этапы конвейера (`.github/workflows/ci-cd.yml`)

Конвейер запускается на `push` в `main`, `pull_request` в `main` и вручную (`workflow_dispatch`):

1. **`build`** — компиляция backend (`./backend/mvnw -f backend/pom.xml -B compile test-compile`) и сборка frontend (`npm ci`, `npm --prefix frontend ci`, `npm --prefix frontend run build`).
2. **`static-analysis`** (`needs: [build]`) — Spotless, Checkstyle, SpotBugs, Prettier, ESLint (`--max-warnings=0`) и Redocly OpenAPI lint (`docs/api/openapi.yaml`).
3. **`test`** (`needs: [build]`) — модульные тесты JUnit 5 с отчётом JaCoCo и Vitest с покрытием (`coverage:frontend`), загрузка отчётов в артефакты.
4. **`integration-test`** (`needs: [build]`, параллельно с `static-analysis` и `test`) — интеграционные тесты `ApiContractIntegrationTest` и `StankevichApplicationTests` на Testcontainers (PostgreSQL), затем валидация `docker compose config`, подъём живого стека Compose и прогон коллекции Bruno (`npm run test:api`).
5. **`docker-build`** (`needs: [static-analysis, test, integration-test]`) — сборка Docker-образов backend (корневой multi-stage `Dockerfile`) и frontend (`frontend/Dockerfile`) с кэшированием слоёв Buildx.
6. **`publish`** (`needs: [docker-build]`) — аутентификация в `ghcr.io` через встроенный секрет `${{ secrets.GITHUB_TOKEN }}` (`permissions: packages: write`) и публикация образа `ghcr.io/eegang/stanckevich` (`pr-<num>`, `sha-<short>`, `latest` для `main`).

Секреты (токены реестра и пароли БД) **не хранятся** в файле конфигурации конвейера и не попадают в Docker-образ.

---

## 3. Защита основной ветки `main`

Для автоматического запрета слияния при упавших проверках настроена спецификация защиты ветки `main` (обязательные статусы: `build`, `static-analysis`, `test`, `integration-test`, `docker-build`, режим `strict: true`):

```json
{
  "required_status_checks": {
    "strict": true,
    "contexts": ["build", "static-analysis", "test", "integration-test", "docker-build"]
  },
  "enforce_admins": true,
  "required_pull_request_reviews": null,
  "restrictions": null
}
```

> **Примечание по правам доступа:** при попытке применить правило через GitHub API под учётной записью `RaYyan10973` (`push: true`, `admin: false`) получена ошибка `HTTP 404`. Применение правила выполняется владельцем репозитория `eegang` в **Settings → Branches → Branch protection rules** (либо через `gh api --method PUT repos/eegang/Stanckevich/branches/main/protection`).

---

## 4. Протокол моделирования отказа и проверки воспроизводимости

1. **Моделирование отказа (`cf63342`, run [`50660396560`](https://github.com/eegang/Stanckevich/actions/runs/50660396560)):**
   - В `IdempotencyServiceTest` добавлен намеренно падающий тест `deliberateFailureSimulationForCiGate` (`assertThat(1).isEqualTo(2)`).
   - Результат конвейера: `build` (`pass`, 1m17s), `static-analysis` (`pass`, 48s), `test` (**`fail`**, 28s — `Tests run: 41, Failures: 1`), `docker-build` (`skipping`), `publish` (`skipping`).
   - Скриншот: [`screenshots/03_ci_failed_and_pr_blocked.png`](screenshots/03_ci_failed_and_pr_blocked.png).
2. **Устранение ошибки и успешный прогон (`4d7071e`, run [`50661851290`](https://github.com/eegang/Stanckevich/actions/runs/50661851290)):**
   - Коммит `cf63342` откачен (`git revert`), на этапе `static-analysis` зафиксирован и устранён повторным запуском временный сбой сети Maven Central при загрузке `apache-maven-3.10.2-bin.zip`.
   - Итог всех 5 этапов: `build` (`pass`, 43s), `static-analysis` (`pass`, 58s), `test` (`pass`, 32s), `docker-build` (`pass`, 2m7s), `publish` (`pass`, 34s — образ опубликован в `ghcr.io/eegang/stanckevich`).
   - Статус PR #8: `mergeStateStatus: CLEAN`. Скриншот: [`screenshots/04_ci_green_ghcr_and_pr_ready.png`](screenshots/04_ci_green_ghcr_and_pr_ready.png).
3. **Проверка сохранности данных в томе `pgdata` и воспроизводимости:**
   - Скриншоты локального запуска и перезапуска контейнеров: [`screenshots/01_docker_build_and_compose.png`](screenshots/01_docker_build_and_compose.png), [`screenshots/02_volume_persistence_check.png`](screenshots/02_volume_persistence_check.png).
   - После `docker compose down && docker compose up -d` заявка `ec4b9343-fb26-4fb3-ac9c-0e0766ba0fa5` сохранилась в PostgreSQL (`HTTP 200`, `total_requests = 4`).
   - Развёртывание из чистого клона (`/tmp/stankevich-clean-repro`) выполнено строго по [`deployment_instruction.md`](deployment_instruction.md) без ручных правок.
