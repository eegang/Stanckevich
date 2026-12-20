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
4. **`docker-build`** (`needs: [static-analysis, test]`) — сборка Docker-образов backend (корневой multi-stage `Dockerfile`) и frontend (`frontend/Dockerfile`) с кэшированием слоёв Buildx.
5. **`publish`** (`needs: [docker-build]`) — аутентификация в `ghcr.io` через встроенный секрет `${{ secrets.GITHUB_TOKEN }}` (`permissions: packages: write`) и публикация образа `ghcr.io/eegang/stanckevich` (`pr-<num>`, `sha-<short>`, `latest` для `main`).

Секреты (токены реестра и пароли БД) **не хранятся** в файле конфигурации конвейера и не попадают в Docker-образ.

---

## 3. Защита основной ветки `main`

Для автоматического запрета слияния при упавших проверках настроена спецификация защиты ветки `main` (обязательные статусы: `build`, `static-analysis`, `test`, `docker-build`, режим `strict: true`):

```json
{
  "required_status_checks": {
    "strict": true,
    "contexts": ["build", "static-analysis", "test", "docker-build"]
  },
  "enforce_admins": true,
  "required_pull_request_reviews": null,
  "restrictions": null
}
```

> **Примечание по правам доступа:** при попытке применить правило через GitHub API под учётной записью `RaYyan10973` (`push: true`, `admin: false`) получена ошибка `HTTP 404`. Применение правила выполняется владельцем репозитория `eegang` в **Settings → Branches → Branch protection rules** (либо через `gh api --method PUT repos/eegang/Stanckevich/branches/main/protection`).

---

## 4. Протокол моделирования отказа и проверки воспроизводимости

*Заполняется точными ID запусков GitHub Actions после выполнения прогонов на PR #8.*
