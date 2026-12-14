import {
  AppSummary,
  DashboardSession,
  OverviewMetrics,
  ParticipantConfig,
  TransactionAuditData,
  TransactionListPage,
} from "./types";

const TAEF_API_URL = "http://localhost:8080";
const TOKEN_KEY = "taef_dashboard_token";

export function getStoredSessionToken(): string | null {
  try {
    return sessionStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

export function setStoredSessionToken(token: string | null): void {
  try {
    if (token) {
      sessionStorage.setItem(TOKEN_KEY, token);
    } else {
      sessionStorage.removeItem(TOKEN_KEY);
    }
  } catch {
    // ignore
  }
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const token = getStoredSessionToken();
  const headers: Record<string, string> = {
    Accept: "application/json",
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers["Authorization"] = `Bearer ${token}`;
  }

  if (options.body && typeof options.body === "string" && !headers["Content-Type"]) {
    headers["Content-Type"] = "application/json";
  }

  const res = await fetch(`${TAEF_API_URL}${path}`, {
    ...options,
    headers,
  });

  if (!res.ok) {
    let msg = `HTTP ${res.status}: ${res.statusText}`;
    try {
      const err = await res.json();
      if (err.message) msg = err.message;
      else if (err.error) msg = `${err.error}: ${err.message || ""}`.trim();
    } catch {
      // ignore
    }
    const error = new Error(msg) as Error & { status?: number };
    error.status = res.status;
    throw error;
  }

  return res.json() as Promise<T>;
}

export const api = {
  async login(credential: string): Promise<DashboardSession> {
    const session = await request<DashboardSession>("/api/v1/dashboard/auth/login", {
      method: "POST",
      body: JSON.stringify({ credential }),
    });
    setStoredSessionToken(session.token);
    return session;
  },

  async logout(): Promise<void> {
    try {
      await request("/api/v1/dashboard/auth/logout", { method: "POST" });
    } catch {
      // ignore network errors on logout
    } finally {
      setStoredSessionToken(null);
    }
  },

  async getMe(): Promise<{ authenticated: boolean; principal: string; role: string; authorizedAppIds: string[] }> {
    return request("/api/v1/dashboard/auth/me");
  },

  async getApps(): Promise<AppSummary[]> {
    return request<AppSummary[]>("/api/v1/dashboard/apps");
  },

  async getOverview(appId: string): Promise<OverviewMetrics> {
    return request<OverviewMetrics>(`/api/v1/dashboard/tenants/${encodeURIComponent(appId)}/overview`);
  },

  async getTransactions(
    appId: string,
    params: { search?: string; state?: string; page?: number; size?: number } = {}
  ): Promise<TransactionListPage> {
    const qs = new URLSearchParams();
    if (params.search?.trim()) qs.set("search", params.search.trim());
    if (params.state && params.state !== "ALL") qs.set("state", params.state.toUpperCase());
    if (params.page != null) qs.set("page", params.page.toString());
    if (params.size != null) qs.set("size", params.size.toString());

    return request<TransactionListPage>(
      `/api/v1/dashboard/tenants/${encodeURIComponent(appId)}/transactions?${qs.toString()}`
    );
  },

  async getTransactionAudit(appId: string, txId: string): Promise<TransactionAuditData> {
    return request<TransactionAuditData>(
      `/api/v1/dashboard/tenants/${encodeURIComponent(appId)}/transactions/${encodeURIComponent(txId)}/audit`
    );
  },

  async getParticipants(appId: string): Promise<ParticipantConfig[]> {
    return request<ParticipantConfig[]>(`/api/v1/dashboard/tenants/${encodeURIComponent(appId)}/participants`);
  },
};

