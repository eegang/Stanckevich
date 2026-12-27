import { useEffect } from "react";
import { BrowserRouter, Navigate, Route, Routes, useLocation } from "react-router-dom";
import { authApi } from "../services/api";
import { useAuth } from "../features/auth/model/auth";
import { ROLE_ROUTE } from "../shared/lib/constants";
import type { Role } from "../shared/types";
import { AppLayout } from "../widgets/layout/AppLayout";
import LoginPage from "../pages/LoginPage";
import RegisterPage from "../pages/RegisterPage";
import ClientDashboard from "../pages/ClientDashboard";
import ManagerDashboard from "../pages/ManagerDashboard";
import TechnicianDashboard from "../pages/TechnicianDashboard";
import ClientRequestsPage from "../pages/ClientRequestsPage";
import NewRequestPage from "../pages/NewRequestPage";
import RequestDetailPage from "../pages/RequestDetailPage";
import ManagerRequestsPage from "../pages/ManagerRequestsPage";
import TechnicianRequestsPage from "../pages/TechnicianRequestsPage";
import ManagerUsersPage from "../pages/ManagerUsersPage";

function RoleLayoutRoute({ allowedRole }: { allowedRole: Role }) {
  const { isAuthenticated, user } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    const callbackUrl = encodeURIComponent(`${location.pathname}${location.search}`);
    return <Navigate to={`/login?callbackUrl=${callbackUrl}`} replace />;
  }

  if (user?.role !== allowedRole) {
    return <Navigate to={user ? ROLE_ROUTE[user.role] || "/login" : "/login"} replace />;
  }

  return <AppLayout />;
}

function SessionBootstrap() {
  const { isAuthenticated, token, setUser, logout } = useAuth();

  useEffect(() => {
    if (!isAuthenticated || !token) {
      return;
    }

    let cancelled = false;

    authApi
      .getMe()
      .then((me) => {
        const currentUser = useAuth.getState().user;
        if (!cancelled && JSON.stringify(me) !== JSON.stringify(currentUser)) {
          setUser(me);
        }
      })
      .catch((error: unknown) => {
        console.error(error);
        const status =
          typeof error === "object" && error !== null && "response" in error
            ? (error as { response?: { status?: number } }).response?.status
            : undefined;
        if (!cancelled && (status === 401 || status === 403)) {
          logout();
        }
      });

    return () => {
      cancelled = true;
    };
  }, [isAuthenticated, logout, setUser, token]);

  return null;
}

export default function App() {
  return (
    <BrowserRouter>
      <SessionBootstrap />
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
    </BrowserRouter>
  );
}
