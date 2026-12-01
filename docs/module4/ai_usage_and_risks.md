# Применение ИИ-ассистентов и анализ рисков (Этап 3)

## 1. Задача 1 — Генерация модульных тестов с помощью ИИ

**Инструмент:** ИИ-ассистент в **Antigravity IDE** (Gemini).

### Пример промпта
> «Сгенерируй набор модульных тестов на JUnit 5 + Mockito + AssertJ для сервисов `AttachmentService` и `RequestService` в проекте Stankevich. Охвати позитивные сценарии (успешная загрузка файла, статистика заявок по статусам) и негативные/граничные случаи (пустой файл, неподдерживаемый MIME-тип, имя файла без расширения, отказ при назначении техника на закрытую заявку).»

### Ручная верификация и выявленные ошибки ИИ

При внимательной проверке сгенерированного ИИ кода перед запуском и в процессе компиляции были выявлены следующие неточности:

1. **Галлюцинация имени поля record-класса (`StatusStatsDto`):** ИИ сгенерировал обращение `stats.statusNew()`, хотя в реальном DTO `StatusStatsDto.java` поле объявлено как `long newCount` (с `@JsonProperty("new")`), поэтому корректный метод доступа — `stats.newCount()`. Ошибка поймана компилятором `javac` на этапе `test-compile`.
2. **Особенности окружения Node 26 в Vitest (`auth.test.ts`):** при генерации теста для Zustand-стора `useAuth` (использующего middleware `persist`) ИИ разместил `vi.stubGlobal("localStorage", ...)` перед статическим `import { useAuth } from "./auth"`. Из-за hoisting ES-модулей импорт выполнился раньше заглушки, что привело к ошибке `Cannot read properties of undefined (reading 'setItem')`. Проблема решена вручную через `vi.hoisted(...)` и `Object.defineProperty(globalThis, "localStorage", ...)`.
3. **Недостающие граничные проверки безопасности:** в первоначальном варианте `AttachmentServiceTest` отсутствовал тест на регистронезависимость MIME-типа (`IMAGE/PNG`) и fallback-расширение при загрузке файла без расширения (например, `manual` с `application/pdf`). Оба сценария добавлены вручную.

После внесения правок все **34 unit-теста Backend** и **7 unit-тестов Frontend** прошли успешно.

## 2. Задача 2 — Рефакторинг и документирование кода с помощью ИИ

### Пример промпта
> «Проанализируй `RequestService.java`, `StatusTransitionPolicy.java` и `AccessPolicy.java`. Устрани дублирование загрузки заявки и проверки прав доступа в `RequestService`, а также добавь лаконичные JavaDoc-комментарии на русском языке для классов и публичных методов.»

### Код до и после работы ИИ (`RequestService.java`)

**До:** в методах `getById`, `patch` и `updateStatus` трижды повторялся один и тот же блок поиска заявки и проверки прав:
```java
RepairRequest request =
        requestRepository
                .findWithRelationsById(id)
                .orElseThrow(
                        () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
accessPolicy.checkCanView(currentUser, request);
```

**После:** логика вынесена в приватный метод `loadAuthorizedRequest`, а классы и публичные методы снабжены JavaDoc:
```java
/**
 * Возвращает детальную карточку заявки с вложениями, комментариями и журналом аудита.
 *
 * @param id идентификатор заявки
 * @param currentUser текущий пользователь (для клиента скрываются внутренние комментарии)
 * @return детальное представление заявки
 */
@Transactional(readOnly = true)
public RequestDetailDto getById(UUID id, UserPrincipal currentUser) {
    RepairRequest request = loadAuthorizedRequest(id, currentUser);
    ...
}

private RepairRequest loadAuthorizedRequest(UUID id, UserPrincipal currentUser) {
    RepairRequest request =
            requestRepository
                    .findWithRelationsById(id)
                    .orElseThrow(
                            () -> new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
    accessPolicy.checkCanView(currentUser, request);
    return request;
}
```

### Верификация результата
После применения изменений выполнены `spotless:apply`, `checkstyle:check` (0 нарушений), `spotbugs:check` (`BugInstance size is 0`) и `test` (34/34 теста пройдены без регрессий).

![Сравнение кода до и после рефакторинга ИИ и прогон тестов](screenshots/08_ai_diff_verification.png)

## 3. Ограничения и риски использования ИИ-ассистентов

| Категория риска | Проявление на практике | Мера митигации в команде |
| :--- | :--- | :--- |
| **Галлюцинации API и сигнатур** | Вызов несуществующего метода `stats.statusNew()` вместо `stats.newCount()` | Обязательная компиляция, строгая типизация (`tsc`, `javac`) и ручное ревью диффов |
| **Ошибки среды и жизненного цикла** | Неучёт порядка hoisting ES-модулей при мокировании `localStorage` в Node 26 + Vitest | Локальный прогон всех тестов и проверка на реальном рантайме перед коммитом |
| **Неполное покрытие граничных случаев** | ИИ склонен генерировать «счастливые» пути, пропуская нестандартные входные данные (`IMAGE/PNG`, пустые файлы, пробельные строки) | Чек-лист негативных и граничных сценариев при ревью PR |
| **Неточность промпта** | Без явного указания стека и правил стиля ИИ может использовать устаревшие версии библиотек или нарушать Checkstyle | Фиксация правил стиля (`checkstyle.xml`, `.eslintrc.json`) и их автопроверка в `pre-commit` |
| **Конфиденциальность и утечка секретов** | Риск отправки реальных ключей JWT, паролей БД или закрытой бизнес-логики во внешние облачные LLM | Запрет передачи `.env`, токенов и персональных данных в промптах; использование тестовых сидов |
