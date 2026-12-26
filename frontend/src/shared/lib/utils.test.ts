import { describe, expect, it } from "vitest";
import { ROLE_LABEL, ROLE_ROUTE, STATUS_CONFIG } from "./constants";
import {
  classifyApiError,
  cn,
  escapeCsvCell,
  extractApiError,
  formatDate,
  formatDateTime,
  getPaginationItems,
  getSafeCallbackUrl,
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

  it("exposes status and role constants", () => {
    expect(STATUS_CONFIG.new.label).toBe("Новая");
    expect(STATUS_CONFIG.done.label).toBe("Готово");
    expect(ROLE_LABEL.manager).toBe("Менеджер");
    expect(ROLE_ROUTE.technician).toBe("/technician/dashboard");
  });
});
