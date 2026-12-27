import axios, { type AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from "axios";
import { useAuth } from "../../features/auth/model/auth";
import type { User } from "../types";

const api = axios.create({
  baseURL: import.meta.env.VITE_API_URL || "/api",
  withCredentials: true,
});

const MUTATING_METHODS = new Set(["POST", "PUT", "PATCH", "DELETE"]);
let roleRecheckInFlight = false;

export function isAuthEndpoint(url?: string): boolean {
  if (!url) return false;
  return /(?:^|\/)auth\/(login|register)(?:\?|#|$)/i.test(url);
}

export function isSessionCheckEndpoint(url?: string): boolean {
  if (!url) return false;
  return /(?:^|\/)auth\/(me|logout)(?:\?|#|$)/i.test(url);
}

export function isMutatingMethod(method?: string): boolean {
  if (!method) return false;
  return MUTATING_METHODS.has(method.toUpperCase());
}

export function getCookieValue(
  name: string,
  cookieSource: string = typeof document !== "undefined" ? document.cookie : ""
): string | null {
  if (!cookieSource) return null;
  const prefix = `${name}=`;
  for (const part of cookieSource.split(";")) {
    const trimmed = part.trim();
    if (trimmed.startsWith(prefix)) {
      return decodeURIComponent(trimmed.slice(prefix.length));
    }
  }
  return null;
}

export function attachCsrfHeader(
  config: InternalAxiosRequestConfig,
  cookieSource?: string
): InternalAxiosRequestConfig {
  if (isMutatingMethod(config.method)) {
    const xsrfToken = getCookieValue("XSRF-TOKEN", cookieSource);
    if (xsrfToken && config.headers) {
      const headersWithSet = config.headers as unknown as {
        set?: (headerName: string, value: string) => void;
      };
      if (typeof headersWithSet.set === "function") {
        headersWithSet.set("X-XSRF-TOKEN", xsrfToken);
      } else {
        config.headers["X-XSRF-TOKEN"] = xsrfToken;
      }
    }
  }
  return config;
}

function triggerRoleRecheck(): void {
  if (roleRecheckInFlight || !useAuth.getState().isAuthenticated) {
    return;
  }
  roleRecheckInFlight = true;
  void api
    .get<User>("/auth/me")
    .then((response) => {
      const currentUser = useAuth.getState().user;
      if (JSON.stringify(response.data) !== JSON.stringify(currentUser)) {
        useAuth.getState().setUser(response.data);
      }
    })
    .catch((recheckError: unknown) => {
      const status =
        typeof recheckError === "object" && recheckError !== null && "response" in recheckError
          ? (recheckError as { response?: { status?: number } }).response?.status
          : undefined;
      if (status === 401 || status === 403) {
        useAuth.getState().logout();
      }
    })
    .finally(() => {
      roleRecheckInFlight = false;
    });
}

export function handleApiResponseError(error: AxiosError): Promise<never> {
  const status = error.response?.status;
  const requestUrl = error.config?.url;

  if (status === 401 && !isAuthEndpoint(requestUrl)) {
    if (isSessionCheckEndpoint(requestUrl)) {
      if (useAuth.getState().isAuthenticated) {
        useAuth.getState().logout();
      }
    } else {
      useAuth.getState().logout();
      if (
        typeof window !== "undefined" &&
        window.location.pathname !== "/login" &&
        window.location.pathname !== "/register"
      ) {
        window.location.href = "/login";
      }
    }
  } else if (status === 403 && !isAuthEndpoint(requestUrl) && !isSessionCheckEndpoint(requestUrl)) {
    triggerRoleRecheck();
  }

  return Promise.reject(error);
}

api.interceptors.request.use((config: InternalAxiosRequestConfig) => attachCsrfHeader(config));

api.interceptors.response.use((response: AxiosResponse) => response, handleApiResponseError);

export default api;
