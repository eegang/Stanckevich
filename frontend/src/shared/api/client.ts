import axios, { type AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from "axios";
import { useAuth } from "../../features/auth/model/auth";

const api = axios.create({
  baseURL: import.meta.env.VITE_API_URL || "http://localhost:8080/api",
});

export const API_BASE_URL = import.meta.env.VITE_API_URL || "http://localhost:8080/api";

export function isAuthEndpoint(url?: string): boolean {
  if (!url) return false;
  return /(?:^|\/)auth\/(login|register)(?:\?|#|$)/i.test(url);
}

export function handleApiResponseError(error: AxiosError): Promise<never> {
  if (error.response?.status === 401 && !isAuthEndpoint(error.config?.url)) {
    useAuth.getState().logout();
    if (typeof window !== "undefined" && window.location.pathname !== "/login") {
      window.location.href = "/login";
    }
  }
  return Promise.reject(error);
}

api.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = useAuth.getState().token;
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

api.interceptors.response.use((response: AxiosResponse) => response, handleApiResponseError);

export default api;
