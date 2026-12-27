import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Modal } from "./Modal";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

describe("Modal", () => {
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

  it("renders nothing when closed", () => {
    act(() => {
      root.render(
        <Modal open={false} onClose={vi.fn()} title="Тест">
          <p>Скрыто</p>
        </Modal>
      );
    });

    expect(container.querySelector('[role="dialog"]')).toBeNull();
  });

  it("renders accessible dialog with title and children when open", () => {
    act(() => {
      root.render(
        <Modal open={true} onClose={vi.fn()} title="Назначить техника" size="sm">
          <p>Содержимое модалки</p>
        </Modal>
      );
    });

    const dialog = container.querySelector('[role="dialog"]');
    expect(dialog).not.toBeNull();
    expect(dialog?.getAttribute("aria-modal")).toBe("true");
    const labelledBy = dialog?.getAttribute("aria-labelledby");
    expect(labelledBy).toBeTruthy();
    expect(document.getElementById(labelledBy!)?.textContent).toBe("Назначить техника");
    expect(container.textContent).toContain("Содержимое модалки");
    expect(dialog?.className).toContain("max-w-md");

    act(() => {
      root.render(
        <Modal open={true} onClose={vi.fn()} title="Средняя модалка">
          <p>Default md</p>
        </Modal>
      );
    });
    expect(container.querySelector('[role="dialog"]')?.className).toContain("max-w-xl");
  });

  it("supports lg size and calls onClose on Escape, close button, and backdrop", () => {
    const onClose = vi.fn();

    act(() => {
      root.render(
        <Modal open={true} onClose={onClose} title="Заголовок" size="lg">
          <span>Body</span>
        </Modal>
      );
    });

    const dialog = container.querySelector('[role="dialog"]');
    expect(dialog?.className).toContain("max-w-3xl");

    act(() => {
      document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" }));
    });
    expect(onClose).toHaveBeenCalledTimes(1);

    const closeBtn = container.querySelector('button[aria-label="Закрыть"]') as HTMLButtonElement;
    act(() => {
      closeBtn.click();
    });
    expect(onClose).toHaveBeenCalledTimes(2);

    const backdrop = container.querySelector('[aria-hidden="true"]') as HTMLDivElement;
    act(() => {
      backdrop.click();
    });
    expect(onClose).toHaveBeenCalledTimes(3);
  });
});
