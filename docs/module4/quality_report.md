# Отчёт о качестве кода, линтинге и статическом анализе (Этап 1)

## 1. Внедрённые инструменты

| Задача | Backend (Java 21 / Spring Boot) | Frontend (TypeScript / React) |
| :--- | :--- | :--- |
| Единый стиль редакторов | `.editorconfig` (4 пробела, UTF-8, LF) | `.editorconfig` (2 пробела, UTF-8, LF) |
| Форматирование кода | `spotless-maven-plugin` (`google-java-format` AOSP) | `Prettier 3.3.3` (`.prettierrc`) |
| Линтинг | `maven-checkstyle-plugin` (`checkstyle.xml`, Checkstyle `10.18.2`) | `ESLint 8.57.1` + `@typescript-eslint` + `react-hooks` (`.eslintrc.json`) |
| Статический анализ | `spotbugs-maven-plugin 4.8.6.6` (`Effort=Max`, `Threshold=Low`) | `tsc --noEmit` (`strict: true`, `noUnusedLocals`, `noUnusedParameters`) |
| Автоматизация перед коммитом | Python `pre-commit 4.7.0` (`.pre-commit-config.yaml`) | Python `pre-commit 4.7.0` (`.pre-commit-config.yaml`) |

## 2. Результаты до и после исправлений

| Инструмент | До исправлений | После исправлений | Выполненные действия |
| :--- | :--- | :--- | :--- |
| **Prettier** | Расхождения стиля в **33 файлах** | **0 замечаний** (38 файлов) | Выполнен `npm run format:write` |
| **ESLint** | **4 предупреждения** (`--max-warnings=0` провален): 3× `no-explicit-any` в `LoginPage.tsx`, `RegisterPage.tsx`, `RequestDetailPage.tsx`; 1× `react-refresh/only-export-components` в `AppLayout.tsx` | **0 ошибок, 0 предупреждений** | Добавлен типобезопасный helper `extractApiError()` в `utils.ts`, удалён неиспользуемый экспорт `roleHome` и импорт `ROLE_ROUTE` |
| **Spotless** | Нарушения в **2 тестовых файлах** (`AbstractIntegrationTest.java`, `StatusStatsDtoTest.java`) | **0 нарушений** (78 файлов) | Выполнен `spotless:apply`, стиль унифицирован по Google Java Format AOSP |
| **Checkstyle** | **3 ошибки** `LineLength > 120` (`RepairRequestRepository.java:18`, `OpenApiConfig.java:20`, `StatusTransitionPolicy.java:15`) | **0 нарушений** | Перенесены длинные строки и строковый литерал в `OpenApiConfig.java` |
| **SpotBugs** | **48 срабатываний**: 42× `EI_EXPOSE_REP`/`EI_EXPOSE_REP2` (JPA-сущности и Spring DI) и **6 реальных замечаний** (`2× CT_CONSTRUCTOR_THROW`, `4× DM_CONVERT_CASE`) | **0 ошибок и предупреждений** (`BugInstance size is 0`) | Исправлены реальные ошибки (см. раздел 3), а Spring/JPA-исключения зафиксированы в `spotbugs-exclude.xml` |

![Результаты работы линтеров и форматтеров до и после](screenshots/02_linters_before_after.png)

## 3. Устранённые замечания статического анализа (SpotBugs) и рефакторинг

1. **`CT_CONSTRUCTOR_THROW` (Medium) в `WebConfig.java:24`:** вызов `Files.createDirectories(uploadPath)` в конструкторе `@Configuration`-класса мог выбросить `IllegalStateException`, оставляя объект частично инициализированным (риск Finalizer-атаки). Логика создания директории вынесена в `@PostConstruct public void initUploadDirectory()`.
2. **`CT_CONSTRUCTOR_THROW` (Medium) в `JwtService.java:26`:** класс сервиса объявлен `public final class JwtService`, что исключает наследование и устраняет уязвимость частичной инициализации при ошибке генерации ключа.
3. **`DM_CONVERT_CASE` (Low) в `AuthService.java` (строки 38, 60) и `AttachmentService.java` (строки 85, 89, 157):** вызовы `.toLowerCase()` без указания локали заменены на `.toLowerCase(Locale.ROOT)` (предотвращение багов в турецкой и других локалях).
4. **Рефакторинг обработки ошибок на фронтенде:** повторяющиеся конструкции `catch (error: any) { error.response?.data?.detail ... }` заменены на единую функцию `extractApiError(error: unknown, fallback: string)` в `frontend/src/shared/lib/utils.ts`.

![Результаты статического анализа SpotBugs до и после](screenshots/04_spotbugs_static_analysis.png)

## 4. Проверка блокировки коммита через Git-хук (`pre-commit`)

Установлен Python-инструмент `pre-commit` (`pre-commit install`). При попытке зафиксировать коммит с преднамеренной ошибкой (неформатированная строка и неиспользуемая переменная `badVar` в `frontend/src/shared/lib/utils.ts`) хуки `prettier-check` и `eslint` завершились с кодом `1` и **заблокировали создание коммита**.

![Блокировка некорректного коммита хуком pre-commit](screenshots/03_precommit_hook_block.png)
