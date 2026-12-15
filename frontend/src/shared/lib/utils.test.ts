import { describe, expect, it } from "vitest";
import { classifyApiError, cn, extractApiError, formatDate, formatDateTime } from "./utils";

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

    const rangeErr = { response: { status: 400, data: { detail: "Invalid date range" } } };
    expect(classifyApiError(rangeErr, "Fallback")).toEqual({
      message: "Дата начала периода не может быть позже даты окончания",
      kind: "client",
      status: 400,
    });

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
});
