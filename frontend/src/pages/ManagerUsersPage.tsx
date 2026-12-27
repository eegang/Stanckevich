import { useCallback, useEffect, useState } from "react";
import {
  Building,
  Calendar,
  ChevronDown,
  ChevronUp,
  History,
  KeyRound,
  Mail,
  UserPlus,
} from "lucide-react";
import { Button } from "../shared/ui/Button";
import { Card, CardContent } from "../shared/ui/Card";
import { Input } from "../shared/ui/Input";
import { Modal } from "../shared/ui/Modal";
import { Select } from "../shared/ui/Select";
import { TableSkeleton } from "../shared/ui/Skeleton";
import {
  extractApiError,
  formatDate,
  formatDateTime,
  validatePasswordStrength,
} from "../shared/lib/utils";
import { usersApi } from "../services/api";
import { useAuth } from "../features/auth/model/auth";
import type { Role, User, UserAuditLog } from "../shared/types";

const INITIAL_CREATE_FORM = {
  full_name: "",
  email: "",
  password: "",
  role: "technician" as Role,
  company_name: "",
  phone: "",
};

const USER_AUDIT_ACTION_LABEL: Record<string, string> = {
  user_created: "Создание",
  user_updated: "Изменение",
  password_reset: "Сброс пароля",
};

export default function ManagerUsersPage() {
  const { user: currentUser } = useAuth();
  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [updatingUserId, setUpdatingUserId] = useState<string | null>(null);

  const [createModal, setCreateModal] = useState(false);
  const [createForm, setCreateForm] = useState(INITIAL_CREATE_FORM);
  const [createErrors, setCreateErrors] = useState<Record<string, string>>({});
  const [createSubmitError, setCreateSubmitError] = useState("");
  const [createLoading, setCreateLoading] = useState(false);

  const [resetTarget, setResetTarget] = useState<User | null>(null);
  const [resetPassword, setResetPassword] = useState("");
  const [resetConfirm, setResetConfirm] = useState("");
  const [resetError, setResetError] = useState("");
  const [resetSuccess, setResetSuccess] = useState(false);
  const [resetLoading, setResetLoading] = useState(false);

  const [auditOpen, setAuditOpen] = useState(false);
  const [auditLogs, setAuditLogs] = useState<UserAuditLog[]>([]);
  const [auditLoading, setAuditLoading] = useState(false);
  const [auditError, setAuditError] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    try {
      const data = await usersApi.getAll();
      setUsers(data);
    } catch (error) {
      setLoadError(extractApiError(error, "Не удалось загрузить список пользователей"));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadAuditLogs = useCallback(async () => {
    setAuditLoading(true);
    setAuditError("");
    try {
      const logs = await usersApi.getAuditLogs(50);
      setAuditLogs(logs);
    } catch (error) {
      setAuditError(extractApiError(error, "Не удалось загрузить журнал аудита пользователей"));
    } finally {
      setAuditLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const toggleAudit = () => {
    const next = !auditOpen;
    setAuditOpen(next);
    if (next) {
      void loadAuditLogs();
    }
  };

  const closeCreateModal = () => {
    setCreateModal(false);
    setCreateForm(INITIAL_CREATE_FORM);
    setCreateErrors({});
    setCreateSubmitError("");
  };

  const closeResetModal = () => {
    setResetTarget(null);
    setResetPassword("");
    setResetConfirm("");
    setResetError("");
    setResetSuccess(false);
  };

  const updateCreateField = (field: keyof typeof INITIAL_CREATE_FORM, value: string) => {
    setCreateForm((prev) => ({ ...prev, [field]: value }));
    if (createErrors[field]) {
      setCreateErrors((prev) => ({ ...prev, [field]: "" }));
    }
  };

  const validateCreateForm = () => {
    const nextErrors: Record<string, string> = {};
    if (!createForm.full_name.trim()) nextErrors.full_name = "ФИО обязательно";
    else if (createForm.full_name.trim().length > 150)
      nextErrors.full_name = "Максимум 150 символов";
    if (!createForm.email.trim()) nextErrors.email = "Email обязателен";
    else if (!/\S+@\S+\.\S+/.test(createForm.email)) nextErrors.email = "Неверный формат email";
    const passwordError = validatePasswordStrength(createForm.password);
    if (passwordError) nextErrors.password = passwordError;
    setCreateErrors(nextErrors);
    return Object.keys(nextErrors).length === 0;
  };

  const handleCreateUser = async (event: React.FormEvent) => {
    event.preventDefault();
    setCreateSubmitError("");
    if (!validateCreateForm()) return;

    setCreateLoading(true);
    try {
      const created = await usersApi.create({
        full_name: createForm.full_name.trim(),
        email: createForm.email.trim(),
        password: createForm.password,
        role: createForm.role,
        company_name: createForm.company_name.trim() || undefined,
        phone: createForm.phone.trim() || undefined,
      });
      setUsers((prev) => [created, ...prev]);
      closeCreateModal();
      if (auditOpen) void loadAuditLogs();
    } catch (error) {
      setCreateSubmitError(extractApiError(error, "Не удалось создать пользователя"));
    } finally {
      setCreateLoading(false);
    }
  };

  const handleRoleChange = async (target: User, nextRole: Role) => {
    if (target.id === currentUser?.id || target.role === nextRole) return;
    setActionError("");
    setUpdatingUserId(target.id);
    try {
      const updated = await usersApi.update(target.id, {
        role: nextRole,
        version: target.version,
      });
      setUsers((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
      if (auditOpen) void loadAuditLogs();
    } catch (error) {
      setActionError(extractApiError(error, "Не удалось изменить роль пользователя"));
    } finally {
      setUpdatingUserId(null);
    }
  };

  const handleToggleActive = async (target: User) => {
    if (target.id === currentUser?.id) return;
    setActionError("");
    setUpdatingUserId(target.id);
    try {
      const updated = await usersApi.update(target.id, {
        is_active: !target.is_active,
        version: target.version,
      });
      setUsers((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
      if (auditOpen) void loadAuditLogs();
    } catch (error) {
      setActionError(extractApiError(error, "Не удалось обновить статус пользователя"));
    } finally {
      setUpdatingUserId(null);
    }
  };

  const handleResetPassword = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!resetTarget) return;
    setResetError("");
    setResetSuccess(false);

    const passwordError = validatePasswordStrength(resetPassword);
    if (passwordError) {
      setResetError(passwordError);
      return;
    }
    if (resetPassword !== resetConfirm) {
      setResetError("Пароли не совпадают");
      return;
    }

    setResetLoading(true);
    try {
      await usersApi.resetPassword(resetTarget.id, { new_password: resetPassword });
      setResetPassword("");
      setResetConfirm("");
      setResetSuccess(true);
      if (auditOpen) void loadAuditLogs();
    } catch (error) {
      setResetError(extractApiError(error, "Не удалось сбросить пароль"));
    } finally {
      setResetLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-neutral-900">Пользователи</h1>
          <p className="text-sm text-neutral-500 mt-0.5">Управление учётными записями</p>
        </div>
        <Button onClick={() => setCreateModal(true)}>
          <UserPlus className="h-4 w-4" />
          Добавить пользователя
        </Button>
      </div>

      {actionError && (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
        >
          {actionError}
        </div>
      )}

      <Card>
        {loading ? (
          <CardContent className="pt-5">
            <TableSkeleton rows={5} />
          </CardContent>
        ) : loadError ? (
          <CardContent className="pt-5">
            <div
              role="alert"
              className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
            >
              <span>{loadError}</span>
              <Button size="sm" variant="secondary" onClick={() => void load()}>
                Повторить
              </Button>
            </div>
          </CardContent>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-neutral-200">
                  <th className="text-left py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                    Пользователь
                  </th>
                  <th className="text-left py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                    Роль
                  </th>
                  <th className="text-left py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider hidden md:table-cell">
                    Компания
                  </th>
                  <th className="text-left py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider hidden sm:table-cell">
                    Дата регистрации
                  </th>
                  <th className="text-left py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                    Статус
                  </th>
                  <th className="text-right py-3 px-4 font-medium text-neutral-500 text-xs uppercase tracking-wider">
                    Действия
                  </th>
                </tr>
              </thead>
              <tbody>
                {users.map((user) => {
                  const isSelf = user.id === currentUser?.id;
                  const isUpdating = updatingUserId === user.id;
                  return (
                    <tr
                      key={user.id}
                      className="border-b border-neutral-100 last:border-0 hover:bg-neutral-50 transition-colors"
                    >
                      <td className="py-3 px-4">
                        <div className="flex items-center gap-3">
                          <div
                            className="h-9 w-9 rounded-full flex items-center justify-center text-white text-sm font-medium shrink-0"
                            style={{
                              backgroundColor:
                                user.role === "manager"
                                  ? "#8b5cf6"
                                  : user.role === "technician"
                                    ? "#10b981"
                                    : "#3b82f6",
                            }}
                          >
                            {user.full_name.charAt(0)}
                          </div>
                          <div className="min-w-0">
                            <p className="font-medium text-neutral-900 truncate flex items-center gap-1.5">
                              <span className="truncate">{user.full_name}</span>
                              {isSelf && (
                                <span className="shrink-0 rounded bg-neutral-100 px-1.5 py-0.5 text-[10px] font-medium text-neutral-600">
                                  Вы
                                </span>
                              )}
                            </p>
                            <p className="text-xs text-neutral-500 truncate flex items-center gap-1">
                              <Mail className="h-3 w-3 shrink-0" />
                              {user.email}
                            </p>
                          </div>
                        </div>
                      </td>
                      <td className="py-3 px-4">
                        <select
                          aria-label={`Роль пользователя ${user.full_name}`}
                          value={user.role}
                          disabled={isSelf || isUpdating}
                          title={isSelf ? "Нельзя изменить собственную роль" : undefined}
                          onChange={(event) =>
                            void handleRoleChange(user, event.target.value as Role)
                          }
                          className="rounded-lg border border-neutral-200 bg-white px-2 py-1 text-xs font-medium text-neutral-800 disabled:bg-neutral-100 disabled:text-neutral-500 disabled:cursor-not-allowed"
                        >
                          <option value="client">Клиент</option>
                          <option value="technician">Техник</option>
                          <option value="manager">Менеджер</option>
                        </select>
                      </td>
                      <td className="py-3 px-4 text-neutral-600 hidden md:table-cell">
                        {user.company_name ? (
                          <span className="flex items-center gap-1">
                            <Building className="h-3.5 w-3.5 text-neutral-400" />
                            {user.company_name}
                          </span>
                        ) : (
                          <span className="text-neutral-400">—</span>
                        )}
                      </td>
                      <td className="py-3 px-4 text-neutral-500 hidden sm:table-cell">
                        <span className="flex items-center gap-1">
                          <Calendar className="h-3.5 w-3.5 text-neutral-400" />
                          {formatDate(user.created_at)}
                        </span>
                      </td>
                      <td className="py-3 px-4">
                        <span
                          className={`text-xs font-medium px-2.5 py-0.5 rounded-full ${
                            user.is_active
                              ? "bg-emerald-50 text-emerald-700"
                              : "bg-red-50 text-red-700"
                          }`}
                        >
                          {user.is_active ? "Активен" : "Заблокирован"}
                        </span>
                      </td>
                      <td className="py-3 px-4 text-right">
                        <div className="flex items-center justify-end gap-2">
                          <Button
                            type="button"
                            size="sm"
                            variant="secondary"
                            disabled={isSelf || isUpdating}
                            title={
                              isSelf ? "Используйте «Сменить пароль» в меню профиля" : undefined
                            }
                            aria-label={
                              isSelf
                                ? "Используйте «Сменить пароль» в меню профиля"
                                : `Сбросить пароль пользователя ${user.full_name}`
                            }
                            onClick={() => {
                              setResetTarget(user);
                              setResetPassword("");
                              setResetConfirm("");
                              setResetError("");
                              setResetSuccess(false);
                            }}
                          >
                            <KeyRound className="h-3.5 w-3.5" />
                            Пароль
                          </Button>
                          <Button
                            type="button"
                            size="sm"
                            variant={user.is_active ? "secondary" : "primary"}
                            disabled={isSelf || isUpdating}
                            loading={isUpdating}
                            title={isSelf ? "Нельзя заблокировать собственный аккаунт" : undefined}
                            onClick={() => void handleToggleActive(user)}
                          >
                            {user.is_active ? "Заблокировать" : "Активировать"}
                          </Button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <Card>
        <button
          type="button"
          onClick={toggleAudit}
          aria-expanded={auditOpen}
          className="flex w-full items-center justify-between px-5 py-4 text-left hover:bg-neutral-50 transition-colors rounded-xl"
        >
          <span className="flex items-center gap-2 text-sm font-semibold text-neutral-900">
            <History className="h-4 w-4 text-neutral-500" />
            Журнал аудита пользователей
          </span>
          {auditOpen ? (
            <ChevronUp className="h-4 w-4 text-neutral-500" />
          ) : (
            <ChevronDown className="h-4 w-4 text-neutral-500" />
          )}
        </button>

        {auditOpen && (
          <CardContent className="border-t border-neutral-200 pt-4">
            {auditLoading ? (
              <TableSkeleton rows={3} />
            ) : auditError ? (
              <div
                role="alert"
                className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700"
              >
                <span>{auditError}</span>
                <Button size="sm" variant="secondary" onClick={() => void loadAuditLogs()}>
                  Повторить
                </Button>
              </div>
            ) : auditLogs.length === 0 ? (
              <p className="text-sm text-neutral-400 text-center py-4">Записей аудита пока нет</p>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-xs">
                  <thead>
                    <tr className="border-b border-neutral-200">
                      <th className="text-left py-2 px-3 font-medium text-neutral-500 uppercase tracking-wider">
                        Дата
                      </th>
                      <th className="text-left py-2 px-3 font-medium text-neutral-500 uppercase tracking-wider">
                        Действие
                      </th>
                      <th className="text-left py-2 px-3 font-medium text-neutral-500 uppercase tracking-wider">
                        Пользователь
                      </th>
                      <th className="text-left py-2 px-3 font-medium text-neutral-500 uppercase tracking-wider">
                        Кто выполнил
                      </th>
                      <th className="text-left py-2 px-3 font-medium text-neutral-500 uppercase tracking-wider">
                        Изменение
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {auditLogs.map((log) => (
                      <tr key={log.id} className="border-b border-neutral-100 last:border-0">
                        <td className="py-2 px-3 text-neutral-500 whitespace-nowrap">
                          {formatDateTime(log.created_at)}
                        </td>
                        <td className="py-2 px-3 font-medium text-neutral-900 whitespace-nowrap">
                          {USER_AUDIT_ACTION_LABEL[log.action] ?? log.action}
                        </td>
                        <td className="py-2 px-3 text-neutral-700">
                          {log.target_user_email || log.target_user_id}
                        </td>
                        <td className="py-2 px-3 text-neutral-700">{log.performed_by_name}</td>
                        <td className="py-2 px-3 text-neutral-600 max-w-xs truncate">
                          {log.old_value && log.new_value
                            ? `${log.old_value} → ${log.new_value}`
                            : log.new_value || log.old_value || "—"}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </CardContent>
        )}
      </Card>

      <Modal open={createModal} onClose={closeCreateModal} title="Добавить пользователя" size="md">
        <form onSubmit={handleCreateUser} className="space-y-3">
          {createSubmitError && (
            <div
              role="alert"
              className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
            >
              {createSubmitError}
            </div>
          )}

          <Input
            id="create_full_name"
            label="ФИО"
            placeholder="Иванов Иван Иванович"
            value={createForm.full_name}
            onChange={(event) => updateCreateField("full_name", event.target.value)}
            error={createErrors.full_name}
          />

          <Input
            id="create_email"
            type="email"
            label="Email"
            placeholder="user@company.com"
            value={createForm.email}
            onChange={(event) => updateCreateField("email", event.target.value)}
            error={createErrors.email}
          />

          <Input
            id="create_password"
            type="password"
            label="Пароль"
            placeholder="Минимум 12 символов (A-z, 0-9)"
            value={createForm.password}
            onChange={(event) => updateCreateField("password", event.target.value)}
            error={createErrors.password}
            autoComplete="new-password"
          />

          <Select
            id="create_role"
            label="Роль"
            options={[
              { value: "technician", label: "Техник" },
              { value: "manager", label: "Менеджер" },
              { value: "client", label: "Клиент" },
            ]}
            value={createForm.role}
            onChange={(event) => updateCreateField("role", event.target.value as Role)}
          />

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <Input
              id="create_company_name"
              label="Компания (необязательно)"
              placeholder='ООО "ПромТех"'
              value={createForm.company_name}
              onChange={(event) => updateCreateField("company_name", event.target.value)}
            />
            <Input
              id="create_phone"
              label="Телефон (необязательно)"
              placeholder="+7 (999) 123-45-67"
              value={createForm.phone}
              onChange={(event) => updateCreateField("phone", event.target.value)}
            />
          </div>

          <div className="flex justify-end gap-3 pt-2">
            <Button type="button" variant="secondary" onClick={closeCreateModal}>
              Отмена
            </Button>
            <Button type="submit" loading={createLoading}>
              Создать
            </Button>
          </div>
        </form>
      </Modal>

      <Modal
        open={resetTarget !== null}
        onClose={closeResetModal}
        title="Сбросить пароль"
        size="sm"
      >
        {resetTarget && (
          <form onSubmit={handleResetPassword} className="space-y-3">
            <p className="text-xs text-neutral-600">
              Пользователь:{" "}
              <span className="font-medium text-neutral-900">{resetTarget.full_name}</span> (
              {resetTarget.email}). Все его активные сессии будут завершены.
            </p>
            {resetError && (
              <div
                role="alert"
                className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
              >
                {resetError}
              </div>
            )}
            {resetSuccess && (
              <div
                role="status"
                className="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-sm text-emerald-800"
              >
                Пароль сброшен. Все активные сессии пользователя отозваны.
              </div>
            )}
            <Input
              id="reset_new_password"
              type="password"
              label="Новый пароль"
              placeholder="Минимум 12 символов (A-z, 0-9)"
              value={resetPassword}
              onChange={(event) => setResetPassword(event.target.value)}
              autoComplete="new-password"
            />
            <Input
              id="reset_confirm_password"
              type="password"
              label="Подтверждение пароля"
              value={resetConfirm}
              onChange={(event) => setResetConfirm(event.target.value)}
              autoComplete="new-password"
            />
            <div className="flex justify-end gap-3 pt-2">
              <Button type="button" variant="secondary" onClick={closeResetModal}>
                Закрыть
              </Button>
              <Button type="submit" loading={resetLoading}>
                Сбросить пароль
              </Button>
            </div>
          </form>
        )}
      </Modal>
    </div>
  );
}
