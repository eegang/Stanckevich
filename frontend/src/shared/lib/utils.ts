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
  [
    /^Resource was modified concurrently/i,
    "Данные были изменены другим пользователем. Обновите страницу и повторите действие.",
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
    /^Managers cannot disable their own account$/i,
    "Нельзя заблокировать собственную учётную запись",
  ],
  [/^Managers cannot change their own role$/i, "Нельзя изменить собственную роль"],
  [
    /^Cannot (deactivate|demote|disable) yourself/i,
    "Нельзя деактивировать или понизить собственную учётную запись",
  ],
  [
    /^Cannot demote or deactivate the last active manager$/i,
    "Нельзя понизить или заблокировать последнего активного менеджера",
  ],
  [
    /^Cannot (deactivate|demote) the last active manager/i,
    "Нельзя удалить или заблокировать последнего активного менеджера",
  ],
  [
    /^Cannot deactivate or demote technician with active requests$/i,
    "Нельзя заблокировать или понизить техника, у которого есть активные заявки",
  ],
  [/^Technician must be assigned/i, "Сначала назначьте техника на заявку"],
  [
    /^Machine with this serial number already exists/i,
    "Станок с таким серийным номером уже зарегистрирован с другим названием или типом",
  ],
  [/^Report date range cannot exceed 366 days$/i, "Период отчёта не может превышать 366 дней"],
  [/^Date range cannot exceed/i, "Период отчёта не может превышать 366 дней"],
  [/^CSRF /i, "Ошибка проверки безопасности (CSRF). Обновите страницу и повторите действие."],
  [
    /^Password .*72 (?:UTF-8 )?bytes/i,
    "Пароль превышает максимально допустимую длину (72 байта UTF-8)",
  ],
  [
    /^Password must/i,
    "Пароль должен быть не короче 12 символов, без пробелов по краям и содержать минимум 3 категории символов (заглавные, строчные, цифры, спецсимволы)",
  ],
  [
    /^User was modified by another user$/i,
    "Данные пользователя были изменены другим администратором. Обновите страницу",
  ],
  [
    /^Managers must use change-password for their own account$/i,
    "Для смены собственного пароля используйте «Сменить пароль» в меню профиля",
  ],
  [/^Current password is incorrect$/i, "Текущий пароль указан неверно"],
];

export const PASSWORD_MIN_LENGTH = 12;
export const PASSWORD_MAX_UTF8_BYTES = 72;

const WEAK_EXACT_PASSWORDS = new Set([
  "password123",
  "password1234",
  "password12345",
  "admin1234567",
  "admin12345678",
  "qwerty123456",
  "123456789012",
  "stankevich123",
  "letmein12345",
  "welcome12345",
]);

const WEAK_PASSWORD_MARKERS = [
  "change_me",
  "change-me",
  "changeme",
  "password",
  "qwerty",
  "123456",
  "admin123",
];

export function getUtf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}

export function validatePasswordStrength(password: string): string | null {
  if (!password) return "Пароль обязателен";
  if (password.trim() !== password) return "Пароль не должен начинаться или заканчиваться пробелом";
  if (password.length < PASSWORD_MIN_LENGTH) {
    return `Минимум ${PASSWORD_MIN_LENGTH} символов`;
  }
  if (getUtf8ByteLength(password) > PASSWORD_MAX_UTF8_BYTES) {
    return `Максимум ${PASSWORD_MAX_UTF8_BYTES} байта UTF-8 (для кириллицы — около 36 символов)`;
  }
  const hasLower = /[a-zа-яё]/.test(password);
  const hasUpper = /[A-ZА-ЯЁ]/.test(password);
  const hasDigit = /\d/.test(password);
  const hasSymbol = /[^a-zA-Zа-яА-ЯёЁ\d\s]/.test(password);
  const classes =
    (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSymbol ? 1 : 0);
  if (classes < 3) {
    return "Пароль должен содержать минимум 3 категории символов: заглавные, строчные, цифры, спецсимволы";
  }
  const lower = password.toLowerCase();
  if (WEAK_EXACT_PASSWORDS.has(lower)) {
    return "Слишком простой или распространённый пароль";
  }
  if (WEAK_PASSWORD_MARKERS.some((marker) => lower.includes(marker))) {
    return "Пароль содержит недопустимое словарное или шаблонное сочетание";
  }
  return null;
}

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

export function formatLocalDateRangeBoundary(dateStr: string, endOfDay: boolean): string | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) {
    return null;
  }
  const [year, month, day] = dateStr.split("-").map(Number);
  const date = endOfDay
    ? new Date(year, month - 1, day, 23, 59, 59, 999)
    : new Date(year, month - 1, day, 0, 0, 0, 0);
  if (
    Number.isNaN(date.getTime()) ||
    date.getFullYear() !== year ||
    date.getMonth() !== month - 1 ||
    date.getDate() !== day
  ) {
    return null;
  }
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
  fallback: string,
  role?: string
): string {
  if (!callbackUrl) return fallback;
  const trimmed = callbackUrl.trim();
  if (!trimmed.startsWith("/") || trimmed.startsWith("//") || trimmed.startsWith("/\\")) {
    return fallback;
  }
  const pathOnly = trimmed.split(/[?#]/, 1)[0];
  if (pathOnly === "/login" || pathOnly === "/register") {
    return fallback;
  }
  if (role && !pathOnly.startsWith(`/${role}/`) && pathOnly !== `/${role}`) {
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
