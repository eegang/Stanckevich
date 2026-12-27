import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SearchInput } from "./SearchInput";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

function setInputValue(input: HTMLInputElement, value: string) {
  const nativeValueSetter = Object.getOwnPropertyDescriptor(
    HTMLInputElement.prototype,
    "value"
  )?.set;
  nativeValueSetter?.call(input, value);
  input.dispatchEvent(new Event("input", { bubbles: true }));
}

describe("SearchInput", () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    vi.useFakeTimers();
    container = document.createElement("div");
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => {
      root.unmount();
    });
    container.remove();
    vi.useRealTimers();
  });

  it("debounces rapid user input and calls onChange once", () => {
    const onChange = vi.fn();

    act(() => {
      root.render(
        <SearchInput value="" onChange={onChange} placeholder="Поиск станков..." debounceMs={300} />
      );
    });

    const input = container.querySelector('input[type="search"]') as HTMLInputElement;
    expect(input.placeholder).toBe("Поиск станков...");

    act(() => {
      setInputValue(input, "16");
    });
    act(() => {
      vi.advanceTimersByTime(150);
    });
    expect(onChange).not.toHaveBeenCalled();

    act(() => {
      setInputValue(input, "16К20");
    });
    act(() => {
      vi.advanceTimersByTime(299);
    });
    expect(onChange).not.toHaveBeenCalled();

    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange).toHaveBeenCalledWith("16К20");
  });

  it("syncs external value changes without firing onChange", () => {
    const onChange = vi.fn();

    act(() => {
      root.render(<SearchInput value="initial" onChange={onChange} />);
    });

    const input = container.querySelector('input[type="search"]') as HTMLInputElement;
    expect(input.value).toBe("initial");

    act(() => {
      root.render(<SearchInput value="" onChange={onChange} />);
    });
    expect(input.value).toBe("");

    act(() => {
      vi.advanceTimersByTime(500);
    });
    expect(onChange).not.toHaveBeenCalled();
  });
});
