import { describe, expect, it } from "vitest";
import { cn, extractApiError, formatDate, formatDateTime } from "./utils";

describe("utils", () => {
  it("merges tailwind classes and resolves conflicts", () => {
    expect(cn("px-2 py-1", "px-4", false && "hidden", undefined)).toBe("py-1 px-4");
  });

  it("formats date and datetime in Russian locale", () => {
    const date = new Date("2026-12-01T10:30:00Z");
    expect(formatDate(date)).toMatch(/^\d{2}\.\d{2}\.2026$/);
    expect(formatDateTime("2026-12-01T10:30:00Z")).toMatch(/^\d{2}\.\d{2}\.2026/);
  });

  it("extracts detail from axios-like error and falls back on invalid errors", () => {
    const axiosErr = { response: { data: { detail: "Invalid credentials" } } };
    expect(extractApiError(axiosErr, "Fallback")).toBe("Invalid credentials");
    expect(extractApiError({ response: { data: { detail: "   " } } }, "Fallback")).toBe("Fallback");
    expect(extractApiError(new Error("Network"), "Fallback")).toBe("Fallback");
    expect(extractApiError(null, "Fallback")).toBe("Fallback");
  });
});
