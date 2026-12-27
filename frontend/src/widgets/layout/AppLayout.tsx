import { useMemo, useState, type ElementType, type ReactNode } from "react";
import { Link, Outlet, useLocation, useNavigate } from "react-router-dom";
import {
  KeyRound,
  LayoutDashboard,
  ListChecks,
  LogOut,
  Menu,
  PlusCircle,
  Users,
  Wrench,
  X,
} from "lucide-react";
import { NotificationBell } from "../../shared/ui/NotificationBell";
import { Button } from "../../shared/ui/Button";
import { Input } from "../../shared/ui/Input";
import { Modal } from "../../shared/ui/Modal";
import { ROLE_LABEL } from "../../shared/lib/constants";
import { cn, extractApiError, validatePasswordStrength } from "../../shared/lib/utils";
import { authApi } from "../../services/api";
import { useAuth } from "../../features/auth/model/auth";

type NavItem = {
  label: string;
  href: string;
  icon: ElementType;
};

const navMap: Record<string, NavItem[]> = {
  client: [
    { label: "Обзор", href: "/client/dashboard", icon: LayoutDashboard },
    { label: "Мои заявки", href: "/client/requests", icon: ListChecks },
    { label: "Создать заявку", href: "/client/requests/new", icon: PlusCircle },
  ],
  manager: [
    { label: "Обзор", href: "/manager/dashboard", icon: LayoutDashboard },
    { label: "Все заявки", href: "/manager/requests", icon: ListChecks },
    { label: "Пользователи", href: "/manager/users", icon: Users },
  ],
  technician: [
    { label: "Обзор", href: "/technician/dashboard", icon: LayoutDashboard },
    { label: "Мои заявки", href: "/technician/requests", icon: ListChecks },
  ],
};

export function AppLayout({ children }: { children?: ReactNode }) {
  const location = useLocation();
  const navigate = useNavigate();
  const { user, logout } = useAuth();
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [logoutWarning, setLogoutWarning] = useState("");
  const [logoutLoading, setLogoutLoading] = useState(false);

  const [pwdModalOpen, setPwdModalOpen] = useState(false);
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [pwdErrors, setPwdErrors] = useState<{
    current?: string;
    next?: string;
    confirm?: string;
  }>({});
  const [pwdSubmitError, setPwdSubmitError] = useState("");
  const [pwdSuccess, setPwdSuccess] = useState(false);
  const [pwdLoading, setPwdLoading] = useState(false);

  const items = useMemo(() => (user ? navMap[user.role] || [] : []), [user]);

  if (!user) {
    return <>{children ?? <Outlet />}</>;
  }

  const handleLogout = async () => {
    setLogoutWarning("");
    setLogoutLoading(true);
    try {
      await authApi.logout();
      logout();
      navigate("/login", { replace: true });
    } catch (error) {
      const status =
        typeof error === "object" && error !== null && "response" in error
          ? (error as { response?: { status?: number } }).response?.status
          : undefined;
      if (status === 401) {
        logout();
        navigate("/login", { replace: true });
        return;
      }
      setLogoutWarning(
        "Не удалось подтвердить завершение сессии на сервере. Повторите выход или выполните локальный выход."
      );
    } finally {
      setLogoutLoading(false);
    }
  };

  const forceLocalLogout = () => {
    setLogoutWarning("");
    logout();
    navigate("/login", { replace: true });
  };

  const closePwdModal = () => {
    setPwdModalOpen(false);
    setCurrentPassword("");
    setNewPassword("");
    setConfirmPassword("");
    setPwdErrors({});
    setPwdSubmitError("");
    setPwdSuccess(false);
  };

  const handleChangePassword = async (event: React.FormEvent) => {
    event.preventDefault();
    setPwdSubmitError("");
    setPwdSuccess(false);

    const nextErrors: typeof pwdErrors = {};
    if (!currentPassword) nextErrors.current = "Введите текущий пароль";
    const strengthError = validatePasswordStrength(newPassword);
    if (strengthError) nextErrors.next = strengthError;
    if (newPassword !== confirmPassword) nextErrors.confirm = "Пароли не совпадают";
    setPwdErrors(nextErrors);
    if (Object.keys(nextErrors).length > 0) return;

    setPwdLoading(true);
    try {
      await authApi.changePassword({
        current_password: currentPassword,
        new_password: newPassword,
      });
      setCurrentPassword("");
      setNewPassword("");
      setConfirmPassword("");
      setPwdSuccess(true);
    } catch (error) {
      setPwdSubmitError(extractApiError(error, "Не удалось сменить пароль"));
    } finally {
      setPwdLoading(false);
    }
  };

  return (
    <div className="min-h-screen flex">
      {sidebarOpen && (
        <div
          className="fixed inset-0 bg-black/30 z-30 lg:hidden"
          onClick={() => setSidebarOpen(false)}
        />
      )}

      <aside
        className={cn(
          "fixed lg:static inset-y-0 left-0 z-40 w-64 bg-white border-r border-neutral-200 flex flex-col transition-transform duration-200",
          sidebarOpen ? "translate-x-0" : "-translate-x-full lg:translate-x-0"
        )}
      >
        <div className="h-16 flex items-center px-6 border-b border-neutral-200">
          <Wrench className="h-5 w-5 mr-2.5 text-neutral-900" />
          <span className="text-base font-bold tracking-tight">Stankevich</span>
        </div>

        <nav className="flex-1 px-3 py-4 space-y-1 overflow-y-auto">
          {items.map((item) => {
            const isActive = location.pathname === item.href;
            return (
              <Link
                key={item.href}
                to={item.href}
                onClick={() => setSidebarOpen(false)}
                className={cn(
                  "flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors",
                  isActive
                    ? "bg-neutral-100 text-neutral-900"
                    : "text-neutral-600 hover:bg-neutral-50 hover:text-neutral-900"
                )}
              >
                <item.icon className="h-4.5 w-4.5 shrink-0" />
                {item.label}
              </Link>
            );
          })}
        </nav>

        <div className="px-3 py-4 border-t border-neutral-200 space-y-2">
          <div className="px-3">
            <p className="text-sm font-medium text-neutral-900 truncate">{user.full_name}</p>
            <p className="text-xs text-neutral-500 truncate">{user.email}</p>
          </div>
          {logoutWarning && (
            <div
              role="alert"
              className="mx-1 rounded-lg border border-amber-200 bg-amber-50 p-2 text-xs text-amber-900 space-y-2"
            >
              <p>{logoutWarning}</p>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => void handleLogout()}
                  className="font-medium underline hover:text-amber-950"
                >
                  Повторить
                </button>
                <button
                  type="button"
                  onClick={forceLocalLogout}
                  className="font-medium text-red-700 underline hover:text-red-900"
                >
                  Выйти локально
                </button>
              </div>
            </div>
          )}
          <button
            type="button"
            onClick={() => {
              setSidebarOpen(false);
              setPwdModalOpen(true);
            }}
            className="flex items-center gap-2 px-3 py-2 text-sm text-neutral-600 hover:text-neutral-900 transition-colors w-full rounded-lg hover:bg-neutral-100"
          >
            <KeyRound className="h-4 w-4" />
            Сменить пароль
          </button>
          <button
            type="button"
            disabled={logoutLoading}
            onClick={() => void handleLogout()}
            className="flex items-center gap-2 px-3 py-2 text-sm text-neutral-500 hover:text-red-600 transition-colors w-full rounded-lg hover:bg-red-50 disabled:opacity-50"
          >
            <LogOut className="h-4 w-4" />
            {logoutLoading ? "Выход..." : "Выйти"}
          </button>
        </div>
      </aside>

      <div className="flex-1 flex flex-col min-w-0">
        <header className="h-16 bg-white border-b border-neutral-200 flex items-center px-4 lg:px-8 gap-4">
          <button
            onClick={() => setSidebarOpen((prev) => !prev)}
            className="lg:hidden p-2 -ml-2 text-neutral-600 hover:text-neutral-900 rounded-lg hover:bg-neutral-100"
          >
            {sidebarOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>
          <div className="flex-1" />
          <div className="flex items-center gap-3">
            <NotificationBell />
            <span
              className={cn(
                "text-xs font-medium px-2.5 py-1 rounded-full",
                user.role === "client" && "bg-blue-50 text-blue-700",
                user.role === "manager" && "bg-purple-50 text-purple-700",
                user.role === "technician" && "bg-emerald-50 text-emerald-700"
              )}
            >
              {ROLE_LABEL[user.role]}
            </span>
          </div>
        </header>

        <main className="flex-1 p-4 lg:p-8 overflow-auto">{children ?? <Outlet />}</main>
      </div>

      <Modal open={pwdModalOpen} onClose={closePwdModal} title="Сменить пароль" size="sm">
        <form onSubmit={handleChangePassword} className="space-y-3">
          {pwdSubmitError && (
            <div
              role="alert"
              className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
            >
              {pwdSubmitError}
            </div>
          )}
          {pwdSuccess && (
            <div
              role="status"
              className="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-sm text-emerald-800"
            >
              Пароль успешно изменён. Все остальные сессии завершены.
            </div>
          )}

          <Input
            id="current_password"
            type="password"
            label="Текущий пароль"
            value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)}
            error={pwdErrors.current}
            autoComplete="current-password"
          />
          <Input
            id="new_password"
            type="password"
            label="Новый пароль"
            placeholder="Минимум 12 символов (A-z, 0-9)"
            value={newPassword}
            onChange={(event) => setNewPassword(event.target.value)}
            error={pwdErrors.next}
            autoComplete="new-password"
          />
          <Input
            id="confirm_new_password"
            type="password"
            label="Подтверждение нового пароля"
            value={confirmPassword}
            onChange={(event) => setConfirmPassword(event.target.value)}
            error={pwdErrors.confirm}
            autoComplete="new-password"
          />

          <div className="flex justify-end gap-3 pt-2">
            <Button type="button" variant="secondary" onClick={closePwdModal}>
              Закрыть
            </Button>
            <Button type="submit" loading={pwdLoading}>
              Сохранить
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
