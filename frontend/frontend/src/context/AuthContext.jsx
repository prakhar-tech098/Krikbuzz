import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import {
  authApi,
  clearSession,
  getStoredSession,
  setUnauthorizedHandler,
  storeSession,
} from '../services/api.js';

const AuthContext = createContext(null);

function tokenExpiryMs(token) {
  try {
    const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const { exp } = JSON.parse(atob(payload));
    return exp ? exp * 1000 : null;
  } catch {
    return null;
  }
}

function loadValidSession() {
  const session = getStoredSession();
  if (!session?.token) return null;
  const expiry = tokenExpiryMs(session.token);
  if (expiry !== null && expiry <= Date.now()) {
    clearSession();
    return null;
  }
  return session;
}

export function AuthProvider({ children }) {
  const [session, setSession] = useState(loadValidSession);

  const logout = useCallback(() => {
    clearSession();
    setSession(null);
  }, []);

  const persist = useCallback((data) => {
    const next = { token: data.token, user: data.user };
    storeSession(next);
    setSession(next);
    return next;
  }, []);

  const login = useCallback(async (email, password) => {
    const { data } = await authApi.login(email, password);
    return persist(data);
  }, [persist]);

  const signup = useCallback(async (name, email, password) => {
    const { data } = await authApi.signup(name, email, password);
    return persist(data);
  }, [persist]);

  // Any 401 from a protected call (expired/invalid JWT) signs the user out.
  useEffect(() => {
    setUnauthorizedHandler(logout);
    return () => setUnauthorizedHandler(null);
  }, [logout]);

  // Sign out automatically when the JWT expires.
  useEffect(() => {
    if (!session?.token) return undefined;
    const expiry = tokenExpiryMs(session.token);
    if (expiry === null) return undefined;
    const remaining = expiry - Date.now();
    if (remaining <= 0) {
      logout();
      return undefined;
    }
    const timer = setTimeout(logout, Math.min(remaining, 2 ** 31 - 1));
    return () => clearTimeout(timer);
  }, [session, logout]);

  const value = useMemo(
    () => ({
      user: session?.user ?? null,
      token: session?.token ?? null,
      isAuthenticated: Boolean(session?.token),
      login,
      signup,
      logout,
    }),
    [session, login, signup, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) throw new Error('useAuth must be used inside <AuthProvider>');
  return context;
}