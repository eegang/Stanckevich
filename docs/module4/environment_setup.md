# Настройка среды разработки (Этап 1)

## 1. Выбранный технологический стек

В рамках развития информационной системы **«Stankevich»** (после миграции бэкенда с прототипа FastAPI на целевой стек согласно ADR-001, ADR-002 и ADR-003) используются следующие технологии:

- **Backend:** Java 21 (Eclipse Temurin `21.0.6+7` LTS), Spring Boot `3.4.5` (Web, Security + JWT, Data JPA, Validation, Actuator), Maven Wrapper (`./backend/mvnw`), PostgreSQL 16 + Flyway.
- **Frontend:** TypeScript `5.7+` / React `19.0`, Vite `6.4`, React Router `7`, Zustand `5`, Axios, Tailwind CSS `4`.
- **Качество и тестирование:** Spotless (`google-java-format` AOSP), Checkstyle `10.18.2`, SpotBugs `4.8.6.6`, JUnit 5 + Mockito + JaCoCo `0.8.12`, Prettier `3.3`, ESLint `8.57`, Vitest `2.1` + `@vitest/coverage-v8`, Python `pre-commit 4.7.0`.

## 2. Настройка IDE (VS Code и Antigravity IDE)

Команда использует **Visual Studio Code** и **Antigravity IDE** (обе среды основаны на единой архитектуре расширений и читают общие файлы конфигурации из `.vscode/`), а также сохранена совместимость с **IntelliJ IDEA** через корневой `.editorconfig`.

### Установленные и рекомендованные плагины (`.vscode/extensions.json`)

| Идентификатор расширения | Назначение |
| :--- | :--- |
| `vscjava.vscode-java-pack` | Языковая поддержка Java 21, отладчик, Maven и запуск тестов JUnit 5 |
| `vmware.vscode-boot-dev-pack` | Поддержка Spring Boot, `application.yml`, навигация по бинам и контроллерам |
| `shengchen.vscode-checkstyle` | Подсветка нарушений стиля Checkstyle по правилам `checkstyle.xml` в реальном времени |
| `dbaeumer.vscode-eslint` | Статический линтинг TypeScript/React в редакторе по `.eslintrc.json` |
| `esbenp.prettier-vscode` | Автоформатирование `.ts`, `.tsx`, `.css`, `.json` по `.prettierrc` |
| `EditorConfig.EditorConfig` | Применение единых отступов, кодировки UTF-8 и перевода строк `LF` из `.editorconfig` |
| `sonarsource.sonarlint-vscode` | Встроенный статический анализ кода на лету |
| `vitest.explorer` | Запуск и отладка тестов Vitest из боковой панели IDE |
| `bradlc.vscode-tailwindcss` | Подсказки и проверка классов Tailwind CSS |
| `eamodio.gitlens` | История коммитов, blame и работа с Pull Request |

### Оформление, форматирование и горячие клавиши (`.vscode/settings.json` и `.vscode/tasks.json`)

- **Тема оформления:** `Default Dark Modern` — контрастная тёмная тема с чёткой подсветкой синтаксиса Java и TypeScript/JSX.
- **Единое поведение редактора:** включены `editor.formatOnSave: true`, `files.eol: "\n"`, `files.trimTrailingWhitespace: true`, `files.insertFinalNewline: true`, линейки `editor.rulers: [100, 120]`, автоисправление ESLint и сортировка импортов при сохранении (`source.fixAll.eslint`, `source.organizeImports`).
- **Разделение форматов по языкам:** для Java задано 4 пробела и `redhat.java` + Checkstyle (`${workspaceFolder}/checkstyle.xml`, JDK 21); для TypeScript/React — 2 пробела и `esbenp.prettier-vscode`.

| Действие в VS Code / Antigravity IDE | Горячая клавиша (macOS) | Назначение |
| :--- | :--- | :--- |
| Форматировать документ | `Shift + Option + F` | Ручное применение Prettier / Java Formatter |
| Быстрое исправление (Quick Fix) | `Cmd + .` | Автоисправление ошибок ESLint / Checkstyle / импортов |
| Палитра команд | `Cmd + Shift + P` | Запуск задач из `.vscode/tasks.json` |
| Открыть встроенный терминал | `` Ctrl + ` `` | Запуск `pre-commit`, Maven и Vitest |
| Переход к определению символа | `F12` / `Cmd + Click` | Навигация по сервисам Spring и компонентам React |

![Конфигурация VS Code и Antigravity IDE](screenshots/01_ide_vscode_antigravity_config.png)
