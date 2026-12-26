import { beforeEach, describe, expect, it, vi } from "vitest";
import type { User } from "../../../shared/types";

vi.hoisted(() => {
  const storageMap = new Map<string, string>();
  const mockStorage = {
    getItem: (key: string) => storageMap.get(key) ?? null,
    setItem: (key: string, value: string) => {
      storageMap.set(key, value);
    },
    removeItem: (key: string) => {
      storageMap.delete(key);
    },
    clear: () => {
      storageMap.clear();
    },
    key: (index: number) => Array.from(storageMap.keys())[index] ?? null,
    get length() {
      return storageMap.size;
    },
  };
  Object.defineProperty(globalThis, "localStorage", {
    value: mockStorage,
    configurable: true,
    writable: true,
  });
});

import { useAuth } from "./auth";

const demoUser: User = {
  id: "11111111-1111-1111-1111-111111111111",
  email: "client@test.com",
  full_name: "Петров Алексей",
  role: "client",
  is_active: true,
  created_at: "2026-12-01T00:00:00Z",
};

describe("useAuth store", () => {
  beforeEach(() => {
    useAuth.getState().logout();
  });

  it("starts unauthenticated and updates state on login, setUser, logout", () => {
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(useAuth.getState().token).toBeNull();

    useAuth.getState().login(demoUser, "jwt-123");
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(useAuth.getState().token).toBe("jwt-123");
    expect(useAuth.getState().user?.email).toBe("client@test.com");
    expect(localStorage.getItem("stankevich-auth")).toContain("jwt-123");

    useAuth.getState().setUser({ ...demoUser, full_name: "Новое Имя" });
    expect(useAuth.getState().user?.full_name).toBe("Новое Имя");

    useAuth.getState().logout();
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(useAuth.getState().user).toBeNull();
    expect(useAuth.getState().token).toBeNull();
  });
});
