import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Pagination } from "./Pagination";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

describe("Pagination", () => {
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

  it("renders nothing when totalPages <= 1", () => {
    act(() => {
      root.render(<Pagination page={1} totalPages={1} onPageChange={vi.fn()} />);
    });
    expect(container.innerHTML).toBe("");
  });

  it("renders windowed pages with ellipsis and handles navigation clicks", () => {
    const onPageChange = vi.fn();

    act(() => {
      root.render(<Pagination page={5} totalPages={20} onPageChange={onPageChange} />);
    });

    const buttons = Array.from(container.querySelectorAll("button"));
    const current = container.querySelector('button[aria-current="page"]');
    expect(current?.textContent).toBe("5");
    expect(container.textContent).toContain("…");
    expect(container.textContent).toContain("20");

    const prevBtn = buttons[0];
    const nextBtn = buttons[buttons.length - 1];
    expect(prevBtn.disabled).toBe(false);
    expect(nextBtn.disabled).toBe(false);

    act(() => {
      prevBtn.click();
    });
    expect(onPageChange).toHaveBeenCalledWith(4);

    act(() => {
      nextBtn.click();
    });
    expect(onPageChange).toHaveBeenCalledWith(6);

    const page20Btn = buttons.find((btn) => btn.textContent === "20")!;
    act(() => {
      page20Btn.click();
    });
    expect(onPageChange).toHaveBeenCalledWith(20);
  });

  it("disables prev button on first page and next button on last page", () => {
    act(() => {
      root.render(<Pagination page={1} totalPages={3} onPageChange={vi.fn()} />);
    });
    let buttons = Array.from(container.querySelectorAll("button"));
    expect(buttons[0].disabled).toBe(true);
    expect(buttons[buttons.length - 1].disabled).toBe(false);

    act(() => {
      root.render(<Pagination page={3} totalPages={3} onPageChange={vi.fn()} />);
    });
    buttons = Array.from(container.querySelectorAll("button"));
    expect(buttons[0].disabled).toBe(false);
    expect(buttons[buttons.length - 1].disabled).toBe(true);
  });
});
