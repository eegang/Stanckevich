import { beforeEach, describe, expect, it, vi } from "vitest";
import type { User } from "../../../shared/types";
import { useAuth } from "./auth";

const demoUser: User = {
  id: "11111111-1111-1111-1111-111111111111",
  email: "client@test.com",
  full_name: "Петров Алексей",
  role: "client",
  is_active: true,
  created_at: "2026-12-01T00:00:00Z",
};

describe("useAuth in-memory store", () => {
  const setItemSpy = vi.fn();

  beforeEach(() => {
    setItemSpy.mockClear();
    Object.defineProperty(globalThis, "localStorage", {
      value: {
        getItem: vi.fn(() => null),
        setItem: setItemSpy,
        removeItem: vi.fn(),
        clear: vi.fn(),
        key: vi.fn(() => null),
        length: 0,
      },
      configurable: true,
      writable: true,
    });
    useAuth.setState({ user: null, isAuthenticated: false, authReady: false, sessionEpoch: 0 });
  });

  it("keeps auth purely in memory without persisting tokens or PII to localStorage", () => {
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(useAuth.getState().authReady).toBe(false);
    expect(useAuth.getState().user).toBeNull();
    expect(useAuth.getState().sessionEpoch).toBe(0);
    expect("token" in useAuth.getState()).toBe(false);

    useAuth.getState().login(demoUser);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(useAuth.getState().authReady).toBe(true);
    expect(useAuth.getState().sessionEpoch).toBe(1);
    expect(useAuth.getState().user?.email).toBe("client@test.com");
    expect(setItemSpy).not.toHaveBeenCalled();

    useAuth.getState().setUser({ ...demoUser, full_name: "Новое Имя" });
    expect(useAuth.getState().user?.full_name).toBe("Новое Имя");
    expect(useAuth.getState().sessionEpoch).toBe(1);
    expect(setItemSpy).not.toHaveBeenCalled();

    useAuth.getState().logout();
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(useAuth.getState().authReady).toBe(true);
    expect(useAuth.getState().sessionEpoch).toBe(2);
    expect(useAuth.getState().user).toBeNull();

    useAuth.getState().setAuthReady(false);
    expect(useAuth.getState().authReady).toBe(false);
    expect(useAuth.getState().sessionEpoch).toBe(2);
  });

  it("increments sessionEpoch monotonically across repeated login and logout transitions", () => {
    const e0 = useAuth.getState().sessionEpoch;
    useAuth.getState().login(demoUser);
    const e1 = useAuth.getState().sessionEpoch;
    useAuth.getState().logout();
    const e2 = useAuth.getState().sessionEpoch;
    useAuth.getState().login(demoUser);
    const e3 = useAuth.getState().sessionEpoch;

    expect(e0).toBe(0);
    expect(e1).toBe(1);
    expect(e2).toBe(2);
    expect(e3).toBe(3);
  });
});
