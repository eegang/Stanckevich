import { create } from "zustand";
import type { User } from "../../../shared/types";

interface AuthState {
  user: User | null;
  isAuthenticated: boolean;
  authReady: boolean;
  login: (user: User) => void;
  logout: () => void;
  setUser: (user: User) => void;
  setAuthReady: (ready: boolean) => void;
}

export const useAuth = create<AuthState>()((set) => ({
  user: null,
  isAuthenticated: false,
  authReady: false,
  login: (user) => set({ user, isAuthenticated: true, authReady: true }),
  logout: () => set({ user: null, isAuthenticated: false, authReady: true }),
  setUser: (user) => set({ user, isAuthenticated: true }),
  setAuthReady: (authReady) => set({ authReady }),
}));
