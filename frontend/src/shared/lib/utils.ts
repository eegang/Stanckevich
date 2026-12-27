import { type ClassValue, clsx } from "clsx";
import { twMerge } from "tailwind-merge";
import { AUDIT_ACTION_LABEL, STATUS_CONFIG } from "./constants";
import type { Status } from "../types";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

export function formatDate(date: string | Date): string {
  return new Date(date).toLocaleDateString("ru-RU", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
  });
}

export function formatDateTime(date: string | Date): string {
  return new Date(date).toLocaleString("ru-RU", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

const RFC9457_TRANSLATIONS: Array<[RegExp, string]> = [
  [/^Invalid credentials$/i, "Неверный email или пароль"],
  [/^Email already (exists|registered)$/i, "Пользователь с таким email уже зарегистрирован"],
  [/^Invalid token$/i, "Сессия истекла. Выполните вход повторно"],
  [/^Access denied$/i, "Недостаточно прав для выполнения действия"],
  [/^Only managers can/i, "Действие доступно только менеджеру"],
  [/^Clients cannot/i, "Клиенты не могут выполнять это действие"],
  [/^Request not found$/i, "Заявка не найдена"],
  [/^Technician not found$/i, "Выбранный техник не найден"],
  [/^Comment is required when pausing a request$/i, "Укажите причину приостановки заявки"],
  [/^Pause comment is required$/i, "Укажите причину приостановки заявки"],
  [/^Invalid status transition/i, "Недопустимый переход статуса заявки"],
  [/^Invalid date range$/i, "Дата начала периода не может быть позже даты окончания"],
  [
    /^Cannot assign technician to a completed request$/i,
    "Нельзя назначить техника на завершённую заявку",
  ],
  [/^File size exceeds/i, "Размер файла превышает допустимый лимит (10 МБ)"],
  [
    /^Request was modified by another user$/i,
    "Заявка была изменена другим пользователем. Данные обновлены — повторите действие.",
  ],
  [/^Only clients can create requests$/i, "Создавать заявки может только клиент"],
  [/^Too many requests/i, "Слишком много запросов. Повторите попытку позже"],
  [
    /^Cannot (add comments|upload attachments) to a completed request/i,
    "Нельзя изменять завершённую заявку",
  ],
  [/^Cannot modify a completed request/i, "Нельзя изменять завершённую заявку"],
  [/^Maximum number of attachments/i, "Превышено максимальное количество вложений к заявке"],
  [
    /^Cannot (deactivate|demote|disable) yourself/i,
    "Нельзя деактивировать или понизить собственную учётную запись",
  ],
  [
    /^Cannot (deactivate|demote) the last active manager/i,
    "Нельзя удалить или заблокировать последнего активного менеджера",
  ],
  [/^Date range cannot exceed/i, "Период отчёта не может превышать 366 дней"],
];

const SAFE_EXTENSION_BY_MIME: Record<string, string> = {
  "image/jpeg": ".jpg",
  "image/png": ".png",
  "image/webp": ".webp",
  "application/pdf": ".pdf",
};

export function sanitizeDownloadFilename(fileName: string, mimeType: string): string {
  const safeExt = SAFE_EXTENSION_BY_MIME[mimeType.toLowerCase()];
  const baseName = fileName.replace(/^.*[\\/]/, "").trim();
  const cleanedBase = baseName.replace(/[^a-zA-Z0-9а-яА-ЯёЁ _.-]/g, "_").replace(/^\.+/, "");
  if (!safeExt) {
    return cleanedBase || "attachment";
  }
  const stem = cleanedBase.replace(/(\.[a-zA-Z0-9]{1,10})+$/, "").trim() || "attachment";
  return `${stem}${safeExt}`;
}

export function formatLocalDateInput(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

export function formatLocalDateRangeBoundary(dateStr: string, endOfDay: boolean): string {
  const [year, month, day] = dateStr.split("-").map(Number);
  const date = endOfDay
    ? new Date(year, month - 1, day, 23, 59, 59, 999)
    : new Date(year, month - 1, day, 0, 0, 0, 0);
  return date.toISOString();
}

export function formatAuditAction(action: string): string {
  return AUDIT_ACTION_LABEL[action] ?? action;
}

export function formatStatusLabel(status?: string): string {
  if (!status) return "";
  if (status in STATUS_CONFIG) {
    return STATUS_CONFIG[status as Status].label;
  }
  return status;
}

export function getSafeCallbackUrl(
  callbackUrl: string | null | undefined,
  fallback: string
): string {
  if (!callbackUrl) return fallback;
  const trimmed = callbackUrl.trim();
  if (!trimmed.startsWith("/") || trimmed.startsWith("//") || trimmed.startsWith("/\\")) {
    return fallback;
  }
  return trimmed;
}

const CSV_FORMULA_PREFIX_RE = /^[=+\-@\t\r]/;

export function escapeCsvCell(value: unknown): string {
  const raw = value === null || value === undefined ? "" : String(value);
  const safe = CSV_FORMULA_PREFIX_RE.test(raw) ? `'${raw}` : raw;
  return `"${safe.replace(/"/g, '""')}"`;
}

export type PaginationItem = number | "ellipsis";

export function getPaginationItems(page: number, totalPages: number): PaginationItem[] {
  if (totalPages <= 7) {
    return Array.from({ length: totalPages }, (_, index) => index + 1);
  }

  const current = Math.max(1, Math.min(page, totalPages));

  if (current <= 3) {
    return [1, 2, 3, 4, "ellipsis", totalPages];
  }

  if (current >= totalPages - 2) {
    return [1, "ellipsis", totalPages - 3, totalPages - 2, totalPages - 1, totalPages];
  }

  return [1, "ellipsis", current - 1, current, current + 1, "ellipsis", totalPages];
}

export type ApiErrorKind = "client" | "server" | "network";

export interface ClassifiedApiError {
  message: string;
  kind: ApiErrorKind;
  status?: number;
}

function translateDetail(detail: string): string {
  const trimmed = detail.trim();
  for (const [pattern, translation] of RFC9457_TRANSLATIONS) {
    if (pattern.test(trimmed)) {
      return translation;
    }
  }
  return trimmed;
}

export function classifyApiError(error: unknown, fallback: string): ClassifiedApiError {
  if (typeof error === "object" && error !== null && "response" in error) {
    const response = (
      error as { response?: { status?: number; data?: { detail?: unknown; title?: unknown } } }
    ).response;
    const status = response?.status;
    if (typeof status === "number" && status >= 500) {
      return {
        message: "Ошибка сервиса. Повторите попытку позже или обратитесь к администратору.",
        kind: "server",
        status,
      };
    }
    if (typeof response?.data?.detail === "string" && response.data.detail.trim().length > 0) {
      return {
        message: translateDetail(response.data.detail),
        kind: "client",
        status,
      };
    }
    return { message: fallback, kind: "client", status };
  }

  if (error instanceof Error && /network|timeout|econnrefused/i.test(error.message)) {
    return {
      message: "Сервис временно недоступен. Проверьте подключение к сети.",
      kind: "network",
    };
  }

  return { message: fallback, kind: "network" };
}

export function extractApiError(error: unknown, fallback: string): string {
  return classifyApiError(error, fallback).message;
}
