import { describe, expect, it } from "vitest";
import { ROLE_LABEL, ROLE_ROUTE, STATUS_CONFIG } from "./constants";
import {
  classifyApiError,
  cn,
  escapeCsvCell,
  extractApiError,
  formatAuditAction,
  formatDate,
  formatDateTime,
  formatLocalDateInput,
  formatLocalDateRangeBoundary,
  formatStatusLabel,
  getPaginationItems,
  getSafeCallbackUrl,
  getUtf8ByteLength,
  sanitizeDownloadFilename,
  validatePasswordStrength,
} from "./utils";

describe("utils", () => {
  it("merges tailwind classes and resolves conflicts", () => {
    expect(cn("px-2 py-1", "px-4", false && "hidden", undefined)).toBe("py-1 px-4");
  });

  it("formats date and datetime in Russian locale", () => {
    const date = new Date("2026-12-01T10:30:00Z");
    expect(formatDate(date)).toMatch(/^\d{2}\.\d{2}\.2026$/);
    expect(formatDateTime("2026-12-01T10:30:00Z")).toMatch(/^\d{2}\.\d{2}\.2026/);
  });

  it("translates RFC 9457 detail and distinguishes client, server, and network errors", () => {
    const authErr = { response: { status: 401, data: { detail: "Invalid credentials" } } };
    expect(extractApiError(authErr, "Fallback")).toBe("Неверный email или пароль");

    const dupRegistered = {
      response: { status: 409, data: { detail: "Email already registered" } },
    };
    expect(extractApiError(dupRegistered, "Fallback")).toBe(
      "Пользователь с таким email уже зарегистрирован"
    );

    const dupExists = { response: { status: 409, data: { detail: "Email already exists" } } };
    expect(extractApiError(dupExists, "Fallback")).toBe(
      "Пользователь с таким email уже зарегистрирован"
    );

    const rangeErr = { response: { status: 400, data: { detail: "Invalid date range" } } };
    expect(classifyApiError(rangeErr, "Fallback")).toEqual({
      message: "Дата начала периода не может быть позже даты окончания",
      kind: "client",
      status: 400,
    });

    const conflictErr = {
      response: { status: 409, data: { detail: "Request was modified by another user" } },
    };
    expect(extractApiError(conflictErr, "Fallback")).toContain(
      "Заявка была изменена другим пользователем"
    );

    const rateLimitErr = {
      response: { status: 429, data: { detail: "Too many requests" } },
    };
    expect(extractApiError(rateLimitErr, "Fallback")).toContain("Слишком много запросов");

    expect(
      extractApiError(
        {
          response: { status: 400, data: { detail: "Managers cannot disable their own account" } },
        },
        "Fallback"
      )
    ).toBe("Нельзя заблокировать собственную учётную запись");
    expect(
      extractApiError(
        { response: { status: 400, data: { detail: "Managers cannot change their own role" } } },
        "Fallback"
      )
    ).toBe("Нельзя изменить собственную роль");
    expect(
      extractApiError(
        {
          response: {
            status: 400,
            data: { detail: "Cannot demote or deactivate the last active manager" },
          },
        },
        "Fallback"
      )
    ).toBe("Нельзя понизить или заблокировать последнего активного менеджера");
    expect(
      extractApiError(
        { response: { status: 400, data: { detail: "Report date range cannot exceed 366 days" } } },
        "Fallback"
      )
    ).toBe("Период отчёта не может превышать 366 дней");
    expect(
      extractApiError(
        { response: { status: 409, data: { detail: "Resource was modified concurrently" } } },
        "Fallback"
      )
    ).toContain("Данные были изменены другим пользователем");
    expect(
      extractApiError(
        { response: { status: 403, data: { detail: "CSRF token mismatch" } } },
        "Fallback"
      )
    ).toContain("CSRF");
    expect(
      extractApiError(
        { response: { status: 400, data: { detail: "Password must not exceed 72 UTF-8 bytes" } } },
        "Fallback"
      )
    ).toContain("72 байта");
    expect(
      extractApiError(
        { response: { status: 400, data: { detail: "Password must not exceed 72 bytes" } } },
        "Fallback"
      )
    ).toContain("72 байта");
    expect(
      extractApiError(
        { response: { status: 409, data: { detail: "User was modified by another user" } } },
        "Fallback"
      )
    ).toBe("Данные пользователя были изменены другим администратором. Обновите страницу");
    expect(
      extractApiError(
        {
          response: {
            status: 400,
            data: { detail: "Managers must use change-password for their own account" },
          },
        },
        "Fallback"
      )
    ).toBe("Для смены собственного пароля используйте «Сменить пароль» в меню профиля");
    expect(
      extractApiError(
        {
          response: {
            status: 400,
            data: { detail: "Cannot deactivate or demote technician with active requests" },
          },
        },
        "Fallback"
      )
    ).toContain("активные заявки");
    expect(
      extractApiError(
        { response: { status: 400, data: { detail: "Technician must be assigned first" } } },
        "Fallback"
      )
    ).toBe("Сначала назначьте техника на заявку");
    expect(
      extractApiError(
        {
          response: {
            status: 409,
            data: { detail: "Machine with this serial number already exists with different name" },
          },
        },
        "Fallback"
      )
    ).toContain("серийным номером");

    const passthroughErr = { response: { status: 400, data: { detail: "Custom detail" } } };
    expect(extractApiError(passthroughErr, "Fallback")).toBe("Custom detail");

    const serverErr = { response: { status: 500, data: { detail: "Internal error" } } };
    expect(classifyApiError(serverErr, "Fallback")).toEqual({
      message: "Ошибка сервиса. Повторите попытку позже или обратитесь к администратору.",
      kind: "server",
      status: 500,
    });

    expect(
      extractApiError({ response: { status: 400, data: { detail: "   " } } }, "Fallback")
    ).toBe("Fallback");
    expect(classifyApiError(new Error("Network Error"), "Fallback").kind).toBe("network");
    expect(extractApiError(null, "Fallback")).toBe("Fallback");
  });

  it("validates callbackUrl against open redirects", () => {
    expect(getSafeCallbackUrl("/client/requests", "/client/dashboard")).toBe("/client/requests");
    expect(getSafeCallbackUrl("/manager/requests?page=2", "/manager/dashboard")).toBe(
      "/manager/requests?page=2"
    );
    expect(getSafeCallbackUrl("//evil.com/phish", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("/\\evil.com", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("https://evil.com", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("javascript:alert(1)", "/client/dashboard")).toBe(
      "/client/dashboard"
    );
    expect(getSafeCallbackUrl(null, "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("/login", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("/register?x=1", "/client/dashboard")).toBe("/client/dashboard");
    expect(getSafeCallbackUrl("/manager/users", "/client/dashboard", "client")).toBe(
      "/client/dashboard"
    );
    expect(getSafeCallbackUrl("/client/requests/123", "/client/dashboard", "client")).toBe(
      "/client/requests/123"
    );
    expect(getSafeCallbackUrl("/manager/users", "/manager/dashboard", "manager")).toBe(
      "/manager/users"
    );
  });

  it("validates strong password strength (3-of-4 classes, weak markers, UTF-8 bytes)", () => {
    expect(validatePasswordStrength("")).toBe("Пароль обязателен");
    expect(validatePasswordStrength(" Stankevich2026!")).toContain("пробелом");
    expect(validatePasswordStrength("Short1A")).toContain("12 символов");
    expect(validatePasswordStrength("абвгдЕЖЗИКЛМН1".repeat(3))).toContain("72 байта");
    expect(getUtf8ByteLength("Я".repeat(37))).toBe(74);
    expect(validatePasswordStrength("onlylowercaseandmore")).toContain("3 категории");
    expect(validatePasswordStrength("StankevichOnlyLetters")).toContain("3 категории");
    expect(validatePasswordStrength("Stankevich!@#")).toBeNull();
    expect(validatePasswordStrength("MyPassword123!")).toContain("словарное");
    expect(validatePasswordStrength("SuperQwerty99!")).toContain("словарное");
    expect(validatePasswordStrength("Change_Me_2026!")).toContain("словарное");
    expect(validatePasswordStrength("Stankevich123")).toContain("распространённый");
    expect(validatePasswordStrength("Stankevich2026!")).toBeNull();
  });

  it("escapes CSV cells and mitigates CSV formula injection", () => {
    expect(escapeCsvCell("Обычный текст")).toBe('"Обычный текст"');
    expect(escapeCsvCell('Станок "16К20"')).toBe('"Станок ""16К20"""');
    expect(escapeCsvCell(null)).toBe('""');
    expect(escapeCsvCell(undefined)).toBe('""');
    expect(escapeCsvCell("=CMD|' /C calc'!A0")).toBe("\"'=CMD|' /C calc'!A0\"");
    expect(escapeCsvCell("+1+1")).toBe('"\'+1+1"');
    expect(escapeCsvCell("-2+3")).toBe('"\'-2+3"');
    expect(escapeCsvCell("@SUM(A1:A2)")).toBe('"\'@SUM(A1:A2)"');
    expect(escapeCsvCell("\t=1")).toBe('"\'\t=1"');
    expect(escapeCsvCell("\r=1")).toBe('"\'\r=1"');
  });

  it("generates windowed pagination items with ellipsis", () => {
    expect(getPaginationItems(1, 5)).toEqual([1, 2, 3, 4, 5]);
    expect(getPaginationItems(1, 7)).toEqual([1, 2, 3, 4, 5, 6, 7]);
    expect(getPaginationItems(2, 20)).toEqual([1, 2, 3, 4, "ellipsis", 20]);
    expect(getPaginationItems(10, 20)).toEqual([1, "ellipsis", 9, 10, 11, "ellipsis", 20]);
    expect(getPaginationItems(19, 20)).toEqual([1, "ellipsis", 17, 18, 19, 20]);
  });

  it("exposes status, role, audit, and local date boundary helpers", () => {
    expect(STATUS_CONFIG.new.label).toBe("Новая");
    expect(STATUS_CONFIG.done.label).toBe("Готово");
    expect(ROLE_LABEL.manager).toBe("Менеджер");
    expect(ROLE_ROUTE.technician).toBe("/technician/dashboard");

    expect(formatAuditAction("status_change")).toBe("изменил(а) статус");
    expect(formatAuditAction("unknown_action")).toBe("unknown_action");
    expect(formatStatusLabel("in_progress")).toBe("В процессе");
    expect(formatStatusLabel("custom")).toBe("custom");
    expect(formatStatusLabel(undefined)).toBe("");

    expect(formatLocalDateInput(new Date(2026, 4, 7))).toBe("2026-05-07");
    const startIso = formatLocalDateRangeBoundary("2026-05-07", false)!;
    const endIso = formatLocalDateRangeBoundary("2026-05-07", true)!;
    expect(new Date(startIso).getFullYear()).toBe(2026);
    expect(new Date(startIso).getHours()).toBe(0);
    expect(new Date(endIso).getHours()).toBe(23);
    expect(new Date(endIso).getMilliseconds()).toBe(999);
    expect(formatLocalDateRangeBoundary("", false)).toBeNull();
    expect(formatLocalDateRangeBoundary("2026-02-31", true)).toBeNull();
    expect(formatLocalDateRangeBoundary("invalid", false)).toBeNull();
  });

  it("sanitizes download filenames strictly by MIME extension", () => {
    expect(sanitizeDownloadFilename("акт_осмотра.html", "application/pdf")).toBe("акт_осмотра.pdf");
    expect(sanitizeDownloadFilename("evil.pdf.svg", "application/pdf")).toBe("evil.pdf");
    expect(sanitizeDownloadFilename("../../secret.exe", "image/png")).toBe("secret.png");
    expect(sanitizeDownloadFilename("photo", "image/jpeg")).toBe("photo.jpg");
    expect(sanitizeDownloadFilename("...", "image/webp")).toBe("attachment.webp");
    expect(sanitizeDownloadFilename("notes.txt", "text/plain")).toBe("notes.txt");
    expect(sanitizeDownloadFilename("", "application/octet-stream")).toBe("attachment");
  });
});
