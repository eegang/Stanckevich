import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { StatusBadge } from "./StatusBadge";
import type { Status } from "../types";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

describe("StatusBadge", () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    container = document.createElement("div");
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => {
      root.unmount();
    });
    container.remove();
  });

  it.each<[Status, string]>([
    ["new", "Новая"],
    ["in_progress", "В процессе"],
    ["paused", "Пауза"],
    ["done", "Готово"],
  ])("renders %s status with Russian label and accessible aria-label", (status, label) => {
    act(() => {
      root.render(<StatusBadge status={status} />);
    });

    const badge = container.querySelector("span");
    expect(badge?.textContent).toBe(label);
    expect(badge?.getAttribute("aria-label")).toBe(`Статус: ${label}`);
    expect(badge?.className).toContain("text-xs");
  });

  it("applies md size styling when requested", () => {
    act(() => {
      root.render(<StatusBadge status="done" size="md" />);
    });

    const badge = container.querySelector("span");
    expect(badge?.className).toContain("text-sm");
    expect(badge?.className).toContain("px-3");
  });
});
