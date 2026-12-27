import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AxiosError, AxiosResponse, InternalAxiosRequestConfig } from "axios";
import api, {
  attachCsrfHeader,
  captureSessionEpoch,
  getCookieValue,
  getXsrfCookieToken,
  handleApiResponseError,
  isAuthEndpoint,
  isMutatingMethod,
  isSessionCheckEndpoint,
  type SessionAwareRequestConfig,
} from "./client";
import { useAuth } from "../../features/auth/model/auth";
import type { User } from "../types";

const managerUser: User = {
  id: "22222222-2222-2222-2222-222222222222",
  email: "manager@test.com",
  full_name: "Менеджер Иван",
  role: "manager",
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

describe("API client cookie-only auth, CSRF, and 401/403 handling", () => {
  const originalLocation = window.location;

  beforeEach(() => {
    useAuth.setState({ user: null, isAuthenticated: false, authReady: false, sessionEpoch: 0 });
    useAuth.getState().login(managerUser);
    document.cookie = "XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
    Object.defineProperty(window, "location", {
      configurable: true,
      writable: true,
      value: {
        pathname: "/manager/dashboard",
        search: "",
        href: "http://localhost/manager/dashboard",
      },
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    useAuth.setState({ user: null, isAuthenticated: false, authReady: false, sessionEpoch: 0 });
    Object.defineProperty(window, "location", {
      configurable: true,
      writable: true,
      value: originalLocation,
    });
  });

  it("uses relative /api baseURL with credentials enabled", () => {
    expect(api.defaults.baseURL).toBe("/api");
    expect(api.defaults.withCredentials).toBe(true);
  });

  it("detects auth, session-check endpoints, mutating methods, and parses cookies", () => {
    expect(isAuthEndpoint("/auth/login")).toBe(true);
    expect(isAuthEndpoint("/auth/register")).toBe(true);
    expect(isAuthEndpoint("/api/auth/login?next=/")).toBe(true);
    expect(isAuthEndpoint("/auth/me")).toBe(false);
    expect(isAuthEndpoint(undefined)).toBe(false);

    expect(isSessionCheckEndpoint("/auth/me")).toBe(true);
    expect(isSessionCheckEndpoint("/auth/logout")).toBe(true);
    expect(isSessionCheckEndpoint("/requests")).toBe(false);
    expect(isSessionCheckEndpoint(undefined)).toBe(false);

    expect(isMutatingMethod("post")).toBe(true);
    expect(isMutatingMethod("PATCH")).toBe(true);
    expect(isMutatingMethod("PUT")).toBe(true);
    expect(isMutatingMethod("DELETE")).toBe(true);
    expect(isMutatingMethod("GET")).toBe(false);
    expect(isMutatingMethod(undefined)).toBe(false);

    expect(getCookieValue("XSRF-TOKEN", "foo=1; XSRF-TOKEN=abc%20123; bar=2")).toBe("abc 123");
    expect(getCookieValue("XSRF-TOKEN", "foo=1")).toBeNull();
    expect(getCookieValue("XSRF-TOKEN", "")).toBeNull();

    expect(getXsrfCookieToken("XSRF-TOKEN=legacy; __Host-XSRF-TOKEN=host-signed-token")).toBe(
      "host-signed-token"
    );
    expect(getXsrfCookieToken("XSRF-TOKEN=legacy-only")).toBe("legacy-only");
    expect(getXsrfCookieToken("")).toBeNull();
  });

  it("attaches X-XSRF-TOKEN header on mutating methods without Authorization Bearer", () => {
    const handlers = (
      api.interceptors.request as unknown as {
        handlers: Array<{
          fulfilled: (config: InternalAxiosRequestConfig) => InternalAxiosRequestConfig;
        }>;
      }
    ).handlers;
    const requestInterceptor = handlers[0].fulfilled;

    document.cookie = "XSRF-TOKEN=csrf-secret-token; path=/";
    const postConfig = requestInterceptor({
      method: "post",
      headers: {},
    } as InternalAxiosRequestConfig);
    expect(postConfig.headers["X-XSRF-TOKEN"]).toBe("csrf-secret-token");
    expect(postConfig.headers.Authorization).toBeUndefined();

    const setSpy = vi.fn();
    attachCsrfHeader(
      {
        method: "PATCH",
        headers: { set: setSpy } as unknown as InternalAxiosRequestConfig["headers"],
      } as InternalAxiosRequestConfig,
      "XSRF-TOKEN=token-via-set"
    );
    expect(setSpy).toHaveBeenCalledWith("X-XSRF-TOKEN", "token-via-set");

    const getConfig = requestInterceptor({
      method: "get",
      headers: {},
    } as InternalAxiosRequestConfig);
    expect(getConfig.headers["X-XSRF-TOKEN"]).toBeUndefined();
    expect(getConfig.headers.Authorization).toBeUndefined();
  });

  it("does NOT logout or redirect on 401 from /auth/login or /auth/register", async () => {
    const loginErr = makeAxiosError(401, "/auth/login");
    await expect(handleApiResponseError(loginErr)).rejects.toBe(loginErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/manager/dashboard");

    const registerErr = makeAxiosError(401, "/auth/register");
    await expect(handleApiResponseError(registerErr)).rejects.toBe(registerErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
  });

  it("clears auth without reloading on 401 from /auth/me or when already on /login", async () => {
    const meErr = makeAxiosError(401, "/auth/me");
    await expect(handleApiResponseError(meErr)).rejects.toBe(meErr);
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(window.location.href).toBe("http://localhost/manager/dashboard");

    useAuth.getState().login(managerUser);
    window.location.pathname = "/login";
    window.location.href = "http://localhost/login";
    const reqErr = makeAxiosError(401, "/requests");
    await expect(handleApiResponseError(reqErr)).rejects.toBe(reqErr);
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(window.location.href).toBe("http://localhost/login");
  });

  it("logs out and redirects to /login?callbackUrl=... on 401 from protected endpoints", async () => {
    window.location.search = "?tab=comments";
    const err = makeAxiosError(401, "/requests");
    await expect(handleApiResponseError(err)).rejects.toBe(err);
    expect(useAuth.getState().isAuthenticated).toBe(false);
    expect(window.location.href).toBe(
      `/login?callbackUrl=${encodeURIComponent("/manager/dashboard?tab=comments")}`
    );
  });

  it("triggers non-looping /auth/me recheck on 403 and updates demoted role", async () => {
    const demotedUser: User = { ...managerUser, role: "client" };
    const getSpy = vi.spyOn(api, "get").mockResolvedValueOnce({
      data: demotedUser,
    } as AxiosResponse<User>);

    const forbiddenErr = makeAxiosError(403, "/users");
    await expect(handleApiResponseError(forbiddenErr)).rejects.toBe(forbiddenErr);
    await vi.waitFor(() => {
      expect(useAuth.getState().user?.role).toBe("client");
    });
    expect(getSpy).toHaveBeenCalledTimes(1);
    expect(getSpy).toHaveBeenCalledWith("/auth/me");
  });

  it("logs out when 403 role recheck returns 401", async () => {
    vi.spyOn(api, "get").mockRejectedValueOnce(makeAxiosError(401, "/auth/me"));

    const forbiddenErr = makeAxiosError(403, "/users");
    await expect(handleApiResponseError(forbiddenErr)).rejects.toBe(forbiddenErr);
    await vi.waitFor(() => {
      expect(useAuth.getState().isAuthenticated).toBe(false);
    });
  });

  it("does not logout on 500 server errors", async () => {
    const serverErr = makeAxiosError(500, "/requests");
    await expect(handleApiResponseError(serverErr)).rejects.toBe(serverErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/manager/dashboard");
  });

  it("ignores canceled/aborted requests without logging out", async () => {
    const canceledErr = {
      isAxiosError: true,
      name: "CanceledError",
      code: "ERR_CANCELED",
      message: "canceled",
      toJSON: () => ({}),
      config: { url: "/auth/me", headers: {} } as InternalAxiosRequestConfig,
    } as AxiosError;

    await expect(handleApiResponseError(canceledErr)).rejects.toBe(canceledErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/manager/dashboard");
  });

  it("captures sessionEpoch and ignores stale /auth/me 401 after a fresh login", async () => {
    // Simulate startup unauthenticated state when GET /auth/me is dispatched
    useAuth.setState({ user: null, isAuthenticated: false, authReady: false, sessionEpoch: 0 });
    const startupConfig = captureSessionEpoch({
      url: "/auth/me",
      method: "get",
      headers: {},
    } as InternalAxiosRequestConfig);
    expect(startupConfig._sessionEpoch).toBe(0);

    // Existing epoch is preserved if captureSessionEpoch runs again
    useAuth.getState().login(managerUser);
    expect(useAuth.getState().sessionEpoch).toBe(1);
    expect(captureSessionEpoch(startupConfig)._sessionEpoch).toBe(0);

    // Now the stale startup GET /auth/me resolves with 401 after login completed
    const staleMeErr: AxiosError = {
      ...makeAxiosError(401, "/auth/me"),
      config: startupConfig as SessionAwareRequestConfig,
    };

    await expect(handleApiResponseError(staleMeErr)).rejects.toBe(staleMeErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(useAuth.getState().user?.email).toBe("manager@test.com");
    expect(window.location.href).toBe("http://localhost/manager/dashboard");

    // Stale 403 from an earlier epoch also does not trigger /auth/me recheck
    const getSpy = vi.spyOn(api, "get");
    const staleForbiddenErr: AxiosError = {
      ...makeAxiosError(403, "/users"),
      config: startupConfig as SessionAwareRequestConfig,
    };
    await expect(handleApiResponseError(staleForbiddenErr)).rejects.toBe(staleForbiddenErr);
    expect(getSpy).not.toHaveBeenCalled();
  });

  it("ignores stale protected 401 from a previous sessionEpoch without redirecting", async () => {
    const staleConfig = captureSessionEpoch({
      url: "/requests",
      method: "get",
      headers: {},
    } as InternalAxiosRequestConfig);

    // User logs out and signs back in with a new session
    useAuth.getState().logout();
    useAuth.getState().login(managerUser);

    const staleReqErr: AxiosError = {
      ...makeAxiosError(401, "/requests"),
      config: staleConfig,
    };

    await expect(handleApiResponseError(staleReqErr)).rejects.toBe(staleReqErr);
    expect(useAuth.getState().isAuthenticated).toBe(true);
    expect(window.location.href).toBe("http://localhost/manager/dashboard");
  });
});
