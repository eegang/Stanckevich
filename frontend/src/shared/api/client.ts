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

export function getXsrfCookieToken(cookieSource?: string): string | null {
  return (
    getCookieValue("__Host-XSRF-TOKEN", cookieSource) ?? getCookieValue("XSRF-TOKEN", cookieSource)
  );
}

export function attachCsrfHeader(
  config: InternalAxiosRequestConfig,
  cookieSource?: string
): InternalAxiosRequestConfig {
  if (isMutatingMethod(config.method)) {
    const xsrfToken = getXsrfCookieToken(cookieSource);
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

export interface SessionAwareRequestConfig extends InternalAxiosRequestConfig {
  _sessionEpoch?: number;
}

export function captureSessionEpoch(config: InternalAxiosRequestConfig): SessionAwareRequestConfig {
  const sessionConfig = config as SessionAwareRequestConfig;
  if (sessionConfig._sessionEpoch === undefined) {
    sessionConfig._sessionEpoch = useAuth.getState().sessionEpoch;
  }
  return sessionConfig;
}

function triggerRoleRecheck(): void {
  if (roleRecheckInFlight || !useAuth.getState().isAuthenticated) {
    return;
  }
  roleRecheckInFlight = true;
  const capturedEpoch = useAuth.getState().sessionEpoch;
  void api
    .get<User>("/auth/me")
    .then((response) => {
      if (capturedEpoch !== useAuth.getState().sessionEpoch) {
        return;
      }
      const currentUser = useAuth.getState().user;
      if (JSON.stringify(response.data) !== JSON.stringify(currentUser)) {
        useAuth.getState().setUser(response.data);
      }
    })
    .catch((recheckError: unknown) => {
      if (axios.isCancel(recheckError) || capturedEpoch !== useAuth.getState().sessionEpoch) {
        return;
      }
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
  if (axios.isCancel(error) || error.code === "ERR_CANCELED") {
    return Promise.reject(error);
  }

  const status = error.response?.status;
  const requestConfig = error.config as SessionAwareRequestConfig | undefined;
  const requestUrl = requestConfig?.url;
  const requestEpoch = requestConfig?._sessionEpoch;

  if (
    requestEpoch !== undefined &&
    requestEpoch !== useAuth.getState().sessionEpoch &&
    (status === 401 || status === 403)
  ) {
    return Promise.reject(error);
  }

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
        const callbackUrl = encodeURIComponent(
          `${window.location.pathname}${window.location.search}`
        );
        window.location.href = `/login?callbackUrl=${callbackUrl}`;
      }
    }
  } else if (status === 403 && !isAuthEndpoint(requestUrl) && !isSessionCheckEndpoint(requestUrl)) {
    triggerRoleRecheck();
  }

  return Promise.reject(error);
}

api.interceptors.request.use((config: InternalAxiosRequestConfig) =>
  attachCsrfHeader(captureSessionEpoch(config))
);

api.interceptors.response.use((response: AxiosResponse) => response, handleApiResponseError);

export default api;
