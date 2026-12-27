import { create } from "zustand";
import type { User } from "../../../shared/types";

interface AuthState {
  user: User | null;
  isAuthenticated: boolean;
  authReady: boolean;
  sessionEpoch: number;
  login: (user: User) => void;
  logout: () => void;
  setUser: (user: User) => void;
  setAuthReady: (ready: boolean) => void;
}

export const useAuth = create<AuthState>()((set) => ({
  user: null,
  isAuthenticated: false,
  authReady: false,
  sessionEpoch: 0,
  login: (user) =>
    set((state) => ({
      user,
      isAuthenticated: true,
      authReady: true,
      sessionEpoch: state.sessionEpoch + 1,
    })),
  logout: () =>
    set((state) => ({
      user: null,
      isAuthenticated: false,
      authReady: true,
      sessionEpoch: state.sessionEpoch + 1,
    })),
  setUser: (user) => set({ user, isAuthenticated: true }),
  setAuthReady: (authReady) => set({ authReady }),
}));
