import { lazy, Suspense, useCallback, useEffect, useRef, useState } from "react";
import { BrowserRouter, Navigate, Route, Routes, useLocation } from "react-router-dom";
import { authApi } from "../services/api";
import { useAuth } from "../features/auth/model/auth";
import { ROLE_ROUTE } from "../shared/lib/constants";
import { extractApiError } from "../shared/lib/utils";
import { Button } from "../shared/ui/Button";
import type { Role } from "../shared/types";
import LoginPage from "../pages/LoginPage";
import RegisterPage from "../pages/RegisterPage";

const AppLayout = lazy(() =>
  import("../widgets/layout/AppLayout").then((module) => ({ default: module.AppLayout }))
);
const ClientDashboard = lazy(() => import("../pages/ClientDashboard"));
const ManagerDashboard = lazy(() => import("../pages/ManagerDashboard"));
const TechnicianDashboard = lazy(() => import("../pages/TechnicianDashboard"));
const ClientRequestsPage = lazy(() => import("../pages/ClientRequestsPage"));
const NewRequestPage = lazy(() => import("../pages/NewRequestPage"));
const RequestDetailPage = lazy(() => import("../pages/RequestDetailPage"));
const ManagerRequestsPage = lazy(() => import("../pages/ManagerRequestsPage"));
const TechnicianRequestsPage = lazy(() => import("../pages/TechnicianRequestsPage"));
const ManagerUsersPage = lazy(() => import("../pages/ManagerUsersPage"));

function PageLoader() {
  return (
    <div className="min-h-screen flex items-center justify-center bg-neutral-50 text-sm text-neutral-500">
      Загрузка...
    </div>
  );
}

function RoleLayoutRoute({ allowedRole }: { allowedRole: Role }) {
  const { isAuthenticated, user, authReady } = useAuth();
  const location = useLocation();

  if (!authReady) {
    return <PageLoader />;
  }

  if (!isAuthenticated) {
    const callbackUrl = encodeURIComponent(`${location.pathname}${location.search}`);
    return <Navigate to={`/login?callbackUrl=${callbackUrl}`} replace />;
  }

  if (user?.role !== allowedRole) {
    return <Navigate to={user ? ROLE_ROUTE[user.role] || "/login" : "/login"} replace />;
  }

  return (
    <Suspense fallback={<PageLoader />}>
      <AppLayout />
    </Suspense>
  );
}

function SessionBootstrap({
  onBootstrapError,
  retryKey,
}: {
  onBootstrapError: (message: string | null) => void;
  retryKey: number;
}) {
  const isAuthenticated = useAuth((state) => state.isAuthenticated);
  const controllerRef = useRef<AbortController | null>(null);

  useEffect(() => {
    if (isAuthenticated && controllerRef.current) {
      controllerRef.current.abort();
      controllerRef.current = null;
      onBootstrapError(null);
    }
  }, [isAuthenticated, onBootstrapError]);

  useEffect(() => {
    const state = useAuth.getState();
    if (state.authReady || state.isAuthenticated) {
      return;
    }

    const controller = new AbortController();
    controllerRef.current = controller;
    const capturedEpoch = state.sessionEpoch;
    let cancelled = false;
    onBootstrapError(null);

    authApi
      .getMe({ signal: controller.signal })
      .then((me) => {
        if (!cancelled && capturedEpoch === useAuth.getState().sessionEpoch) {
          onBootstrapError(null);
          useAuth.getState().login(me);
        }
      })
      .catch((error: unknown) => {
        if (cancelled || capturedEpoch !== useAuth.getState().sessionEpoch) {
          return;
        }
        const status =
          typeof error === "object" && error !== null && "response" in error
            ? (error as { response?: { status?: number } }).response?.status
            : undefined;
        if (status === 401) {
          onBootstrapError(null);
          useAuth.getState().logout();
        } else {
          onBootstrapError(
            extractApiError(
              error,
              "Не удалось проверить сессию. Проверьте подключение и повторите."
            )
          );
        }
      })
      .finally(() => {
        if (controllerRef.current === controller) {
          controllerRef.current = null;
        }
      });

    return () => {
      cancelled = true;
      controller.abort();
      if (controllerRef.current === controller) {
        controllerRef.current = null;
      }
    };
  }, [onBootstrapError, retryKey]);

  return null;
}

export default function App() {
  const [bootstrapError, setBootstrapError] = useState<string | null>(null);
  const [retryKey, setRetryKey] = useState(0);
  const isAuthenticated = useAuth((state) => state.isAuthenticated);
  const authReady = useAuth((state) => state.authReady);

  const handleRetryBootstrap = useCallback(() => {
    setBootstrapError(null);
    setRetryKey((prev) => prev + 1);
  }, []);

  const showBootstrapError = bootstrapError !== null && !authReady && !isAuthenticated;

  return (
    <BrowserRouter>
      <SessionBootstrap onBootstrapError={setBootstrapError} retryKey={retryKey} />
      {showBootstrapError ? (
        <div className="min-h-screen flex items-center justify-center bg-neutral-50 px-4">
          <div className="w-full max-w-sm rounded-xl border border-neutral-200 bg-white p-6 text-center space-y-4">
            <h1 className="text-lg font-semibold text-neutral-900">Ошибка подключения</h1>
            <p className="text-sm text-neutral-600">{bootstrapError}</p>
            <div className="flex justify-center gap-3">
              <Button onClick={handleRetryBootstrap}>Повторить</Button>
              <Button
                variant="secondary"
                onClick={() => {
                  setBootstrapError(null);
                  useAuth.getState().logout();
                }}
              >
                Перейти ко входу
              </Button>
            </div>
          </div>
        </div>
      ) : (
        <Suspense fallback={<PageLoader />}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />

            <Route element={<RoleLayoutRoute allowedRole="client" />}>
              <Route path="/client/dashboard" element={<ClientDashboard />} />
              <Route path="/client/requests" element={<ClientRequestsPage />} />
              <Route path="/client/requests/new" element={<NewRequestPage />} />
              <Route path="/client/requests/:id" element={<RequestDetailPage />} />
            </Route>

            <Route element={<RoleLayoutRoute allowedRole="manager" />}>
              <Route path="/manager/dashboard" element={<ManagerDashboard />} />
              <Route path="/manager/requests" element={<ManagerRequestsPage />} />
              <Route path="/manager/requests/:id" element={<RequestDetailPage />} />
              <Route path="/manager/users" element={<ManagerUsersPage />} />
            </Route>

            <Route element={<RoleLayoutRoute allowedRole="technician" />}>
              <Route path="/technician/dashboard" element={<TechnicianDashboard />} />
              <Route path="/technician/requests" element={<TechnicianRequestsPage />} />
              <Route path="/technician/requests/:id" element={<RequestDetailPage />} />
            </Route>

            <Route path="*" element={<Navigate to="/login" replace />} />
          </Routes>
        </Suspense>
      )}
    </BrowserRouter>
  );
}
