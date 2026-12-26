import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AxiosError, InternalAxiosRequestConfig } from "axios";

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

import api, { handleApiResponseError, isAuthEndpoint } from "./client";
import { useAuth } from "../../features/auth/model/auth";
import type { User } from "../types";

const demoUser: User = {
  id: "11111111-1111-1111-1111-111111111111",
  email: "client@test.com",
  full_name: "Петров Алексей",
  role: "client",
  is_active: true,
  created_at: "2026-12-01T00:00:00Z",
};

function makeAxiosError(status: number, url?: string): AxiosError {
  return {
    isAxiosError: true,
    name: "AxiosError",
    message: `Request failed with status code ${status}`,
    toJSON: () => ({}),
    config: {
      url,
      headers: {},
    } as InternalAxiosRequestConfig,
    response: {
      status,
      statusText: "Error",
      data: {},
      headers: {},
      config: { url, headers: {} } as InternalAxiosRequestConfig,
    },
  };
}

describe("API client 401 handling and interceptors", () => {
  const originalLocation = window.location;

  beforeEach(() => {
    useAuth.getState().login(demoUser, "valid-jwt");
    Object.defineProperty(window, "location", {
      configurable: true,
      writable: true,
      value: { pathname: "/client/dashboard", href: "http://localhost/client/dashboard" },
    });
  });

  afterEach(() => {
    useAuth.getState().logout();
    Object.defineProperty(window, "location", {
      configurable: true,
      writable: true,
      value: originalLocation,
    });
  });

  it("detects auth endpoints accurately", () => {
    expect(isAuthEndpoint("/auth/login")).toBe(true);
    expect(isAuthEndpoint("/auth/register")).toBe(true);
    expect(isAuthEndpoint("http://localhost:8080/api/auth/login?next=/")).toBe(true);
    expect(isAuthEndpoint("/auth/me")).toBe(false);
    expect(isAuthEndpoint("/requests")).toBe(false);
    expect(isAuthEndpoint(undefined)).toBe(false);
  });

  it("does NOT logout or redirect on 401 from /auth/login or /auth/register", async () => {
    const loginErr = makeAxiosError(401, "/auth/login");
    await expect(handleApiResponseError(loginErr)).rejects.toBe(loginErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/client/dashboard");

    const registerErr = makeAxiosError(401, "/auth/register");
    await expect(handleApiResponseError(registerErr)).rejects.toBe(registerErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/client/dashboard");
  });

  it("logs out and redirects to /login on 401 from protected endpoints", async () => {
    const err = makeAxiosError(401, "/requests");
    await expect(handleApiResponseError(err)).rejects.toBe(err);
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(useAuth.getState().token).toBeNull();
    expect(window.location.href).toBe("/login");
  });

  it("logs out without reloading when already on /login", async () => {
    window.location.pathname = "/login";
    window.location.href = "http://localhost/login";

    const err = makeAxiosError(401, "/auth/me");
    await expect(handleApiResponseError(err)).rejects.toBe(err);
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(window.location.href).toBe("http://localhost/login");
  });

  it("does not logout on non-401 errors", async () => {
    const serverErr = makeAxiosError(500, "/requests");
    await expect(handleApiResponseError(serverErr)).rejects.toBe(serverErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/client/dashboard");
  });

  it("attaches Authorization header when token exists", () => {
    const handlers = (
      api.interceptors.request as unknown as {
        handlers: Array<{
          fulfilled: (config: InternalAxiosRequestConfig) => InternalAxiosRequestConfig;
        }>;
      }
    ).handlers;
    const requestInterceptor = handlers[0].fulfilled;

    const authedConfig = requestInterceptor({
      headers: {},
    } as InternalAxiosRequestConfig);
    expect(authedConfig.headers.Authorization).toBe("Bearer valid-jwt");

    useAuth.getState().logout();
    const unauthedConfig = requestInterceptor({
      headers: {},
    } as InternalAxiosRequestConfig);
    expect(unauthedConfig.headers.Authorization).toBeUndefined();
  });
});
