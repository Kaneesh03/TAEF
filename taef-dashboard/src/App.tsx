import React, { useState, useEffect, useCallback } from "react";
import {
  Activity,
  AlertCircle,
  Check,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Clock,
  Copy,
  Database,
  ExternalLink,
  Layers,
  Lock,
  LogOut,
  RefreshCw,
  Scale,
  Search,
  Server,
  Shield,
  ShieldAlert,
  ShieldCheck,
  Sliders,
  X,
} from "lucide-react";
import { api, getStoredSessionToken } from "./api";
import {
  AppSummary,
  DashboardSession,
  OverviewMetrics,
  ParticipantConfig,
  TransactionAuditData,
  TransactionListPage,
} from "./types";

const STATE_COLORS: Record<string, { bg: string; text: string; border: string; dot: string }> = {
  COMPLETED: { bg: "bg-emerald-950/60", text: "text-emerald-300", border: "border-emerald-800", dot: "bg-emerald-400" },
  VERIFIED_SUCCESS: { bg: "bg-emerald-950/60", text: "text-emerald-300", border: "border-emerald-800", dot: "bg-emerald-400" },
  COMPENSATED: { bg: "bg-amber-950/60", text: "text-amber-300", border: "border-amber-800", dot: "bg-amber-400" },
  VERIFIED_FAILURE: { bg: "bg-amber-950/60", text: "text-amber-300", border: "border-amber-800", dot: "bg-amber-400" },
  IN_DOUBT: { bg: "bg-blue-950/60", text: "text-blue-300", border: "border-blue-800", dot: "bg-blue-400" },
  RECOVERY_REQUIRED: { bg: "bg-indigo-950/60", text: "text-indigo-300", border: "border-indigo-800", dot: "bg-indigo-400" },
  MANUAL_ESCALATION: { bg: "bg-rose-950/60", text: "text-rose-300", border: "border-rose-800", dot: "bg-rose-400" },
  RUNNING: { bg: "bg-sky-950/60", text: "text-sky-300", border: "border-sky-800", dot: "bg-sky-400" },
  CREATED: { bg: "bg-neutral-800", text: "text-neutral-300", border: "border-neutral-700", dot: "bg-neutral-500" },
};

export default function App() {
  // Authentication State
  const [session, setSession] = useState<DashboardSession | null>(null);
  const [authChecking, setAuthChecking] = useState(true);
  const [loginCredential, setLoginCredential] = useState("");
  const [loginError, setLoginError] = useState<string | null>(null);
  const [loginLoading, setLoginLoading] = useState(false);

  // Multi-Tenancy State
  const [apps, setApps] = useState<AppSummary[]>([]);
  const [selectedAppId, setSelectedAppId] = useState<string>("");

  // Monitoring Data State
  const [overview, setOverview] = useState<OverviewMetrics | null>(null);
  const [participants, setParticipants] = useState<ParticipantConfig[]>([]);
  const [txPage, setTxPage] = useState<TransactionListPage | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Filter & Pagination State
  const [search, setSearch] = useState("");
  const [debouncedSearch, setDebouncedSearch] = useState("");
  const [stateFilter, setStateFilter] = useState("ALL");
  const [page, setPage] = useState(0);
  const pageSize = 10;
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [lastUpdated, setLastUpdated] = useState<Date | null>(null);

  // Inspection Modal State
  const [inspectTxId, setInspectTxId] = useState<string | null>(null);
  const [auditData, setAuditData] = useState<TransactionAuditData | null>(null);
  const [auditLoading, setAuditLoading] = useState(false);
  const [auditError, setAuditError] = useState<string | null>(null);
  const [activeModalTab, setActiveModalTab] = useState<"fusion" | "evidence" | "timeline">("fusion");
  const [copiedId, setCopiedId] = useState<string | null>(null);

  // Show/hide participant config panel
  const [showParticipants, setShowParticipants] = useState(false);

  // 1. Check existing session on load
  useEffect(() => {
    async function checkAuth() {
      const token = getStoredSessionToken();
      if (!token) {
        setAuthChecking(false);
        return;
      }
      try {
        const me = await api.getMe();
        setSession({
          token,
          principal: me.principal,
          role: me.role,
          authorizedAppIds: me.authorizedAppIds,
          expiresAt: "",
        });
      } catch {
        api.logout();
        setSession(null);
      } finally {
        setAuthChecking(false);
      }
    }
    checkAuth();
  }, []);

  // 2. Debounce search input
  useEffect(() => {
    const timer = setTimeout(() => {
      setDebouncedSearch(search);
      setPage(0);
    }, 300);
    return () => clearTimeout(timer);
  }, [search]);

  // 3. Load applications list when session is active
  const loadApps = useCallback(async () => {
    try {
      const list = await api.getApps();
      setApps(list);
      if (list.length > 0 && !selectedAppId) {
        // Default to Nexa if available, otherwise first app
        const nexa = list.find((a) => a.appId.includes("nexa"));
        setSelectedAppId(nexa ? nexa.appId : list[0].appId);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setError(`Failed to load applications: ${msg}`);
    }
  }, [selectedAppId]);

  useEffect(() => {
    if (session) {
      loadApps();
    }
  }, [session, loadApps]);

  // 4. Load tenant overview & transactions
  const loadTenantData = useCallback(async () => {
    if (!selectedAppId) return;
    setLoading(true);
    try {
      const [ov, txs, parts] = await Promise.all([
        api.getOverview(selectedAppId),
        api.getTransactions(selectedAppId, {
          search: debouncedSearch,
          state: stateFilter,
          page,
          size: pageSize,
        }),
        api.getParticipants(selectedAppId).catch(() => []),
      ]);
      setOverview(ov);
      setTxPage(txs);
      setParticipants(parts);
      setError(null);
      setLastUpdated(new Date());
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setError(msg);
    } finally {
      setLoading(false);
    }
  }, [selectedAppId, debouncedSearch, stateFilter, page]);

  useEffect(() => {
    if (session && selectedAppId) {
      loadTenantData();
    }
  }, [session, selectedAppId, loadTenantData]);

  // 5. Auto-polling interval
  useEffect(() => {
    if (!session || !selectedAppId || !autoRefresh) return;
    const interval = setInterval(() => {
      loadTenantData();
    }, 5000);
    return () => clearInterval(interval);
  }, [session, selectedAppId, autoRefresh, loadTenantData]);

  // Handle Login
  async function handleLogin(e: React.FormEvent) {
    e.preventDefault();
    if (!loginCredential.trim()) return;
    setLoginLoading(true);
    setLoginError(null);
    try {
      const sess = await api.login(loginCredential.trim());
      setSession(sess);
      setLoginCredential("");
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setLoginError(msg);
    } finally {
      setLoginLoading(false);
    }
  }

  // Handle Logout
  async function handleLogout() {
    await api.logout();
    setSession(null);
    setOverview(null);
    setTxPage(null);
    setApps([]);
    setSelectedAppId("");
  }

  // Inspect Transaction Modal
  async function openInspectModal(txId: string) {
    if (!selectedAppId) return;
    setInspectTxId(txId);
    setAuditLoading(true);
    setAuditError(null);
    setAuditData(null);
    setActiveModalTab("fusion");

    try {
      const audit = await api.getTransactionAudit(selectedAppId, txId);
      setAuditData(audit);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setAuditError(msg);
    } finally {
      setAuditLoading(false);
    }
  }

  function copyToClipboard(text: string, id: string) {
    navigator.clipboard.writeText(text);
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 2000);
  }

  // State distribution calculations
  const totalTxs = overview?.totalTransactions ?? 0;
  const countsByState = overview?.countsByState ?? {};
  const statesList = [
    { key: "COMPLETED", label: "Completed", color: "bg-emerald-500", count: countsByState["COMPLETED"] || 0 },
    { key: "COMPENSATED", label: "Compensated", color: "bg-amber-500", count: countsByState["COMPENSATED"] || 0 },
    { key: "VERIFIED_SUCCESS", label: "Pending confirmation", color: "bg-violet-400", count: countsByState["VERIFIED_SUCCESS"] || 0 },
    { key: "VERIFIED_FAILURE", label: "Pending compensation", color: "bg-orange-400", count: countsByState["VERIFIED_FAILURE"] || 0 },
    { key: "IN_DOUBT", label: "In Doubt (Waiting)", color: "bg-blue-500", count: countsByState["IN_DOUBT"] || 0 },
    { key: "MANUAL_ESCALATION", label: "Manual Review", color: "bg-rose-500", count: countsByState["MANUAL_ESCALATION"] || 0 },
    { key: "RUNNING", label: "Running", color: "bg-sky-500", count: countsByState["RUNNING"] || 0 },
    { key: "CREATED", label: "Created", color: "bg-slate-400", count: countsByState["CREATED"] || 0 },
  ];

  if (authChecking) {
    return (
      <div className="min-h-screen bg-neutral-950 flex items-center justify-center text-neutral-400">
        <div className="flex items-center gap-3 text-sm">
          <RefreshCw className="h-5 w-5 animate-spin text-amber-500" />
          <span>Verifying TAEF operator session…</span>
        </div>
      </div>
    );
  }

  // LOGIN SCREEN
  if (!session) {
    return (
      <div className="min-h-screen bg-neutral-950 flex items-center justify-center p-4">
        <div className="w-full max-w-md bg-neutral-900 border border-neutral-800 rounded-2xl p-8 shadow-2xl space-y-6">
          <div className="text-center space-y-2">
            <div className="inline-grid h-12 w-12 place-items-center rounded-2xl bg-amber-500/10 border border-amber-500/20 text-amber-400 mx-auto">
              <Shield className="h-6 w-6" />
            </div>
            <h1 className="text-xl font-bold tracking-tight text-white">TAEF Recovery Engine</h1>
            <p className="text-xs text-neutral-400">
              Trust-Adaptive Evidence Fusion &bull; Standalone Middleware Monitor
            </p>
          </div>

          {loginError && (
            <div className="p-3 rounded-lg border border-rose-800/80 bg-rose-950/40 text-rose-300 text-xs flex items-center gap-2">
              <AlertCircle className="h-4 w-4 shrink-0 text-rose-400" />
              <span>{loginError}</span>
            </div>
          )}

          <form onSubmit={handleLogin} className="space-y-4">
            <div className="space-y-1.5">
              <label className="text-xs font-semibold text-neutral-300 uppercase tracking-wider">
                Operator or Tenant Credential
              </label>
              <div className="relative">
                <Lock className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-500" />
                <input
                  type="password"
                  value={loginCredential}
                  onChange={(e) => setLoginCredential(e.target.value)}
                  placeholder="Enter Master Admin Key or Tenant Key…"
                  required
                  className="w-full rounded-xl border border-neutral-700 bg-neutral-950 py-2.5 pl-9 pr-3 text-sm text-white placeholder-neutral-500 outline-none focus:border-amber-400 focus:ring-1 focus:ring-amber-400"
                />
              </div>
            </div>

            <button
              type="submit"
              disabled={loginLoading}
              className="w-full py-2.5 rounded-xl font-semibold text-xs tracking-wide bg-amber-500 hover:bg-amber-400 text-neutral-950 transition flex items-center justify-center gap-2 disabled:opacity-50 cursor-pointer"
            >
              {loginLoading ? (
                <>
                  <RefreshCw className="h-4 w-4 animate-spin" />
                  <span>Authenticating…</span>
                </>
              ) : (
                <span>Access Monitoring Dashboard</span>
              )}
            </button>
          </form>

          <div className="pt-2 border-t border-neutral-800 text-center text-[11px] text-neutral-500 space-y-1">
            <p>Target Middleware Host: <code className="text-neutral-400">http://localhost:8080</code></p>
            <p>Dashboard Port: <code className="text-neutral-400">8082</code> (Standalone)</p>
          </div>
        </div>
      </div>
    );
  }

  // AUTHENTICATED DASHBOARD VIEW
  return (
    <div className="min-h-screen bg-neutral-950 text-neutral-100 pb-16">
      {/* Top Header */}
      <header className="border-b border-neutral-800 bg-neutral-900/90 backdrop-blur sticky top-0 z-30">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-3.5">
          <div className="flex flex-col md:flex-row md:items-center md:justify-between gap-4">
            {/* Title & Badge */}
            <div className="flex items-center gap-3">
              <div className="h-9 w-9 rounded-xl bg-amber-500/10 border border-amber-500/20 text-amber-400 grid place-items-center">
                <Shield className="h-5 w-5" />
              </div>
              <div>
                <div className="flex items-center gap-2">
                  <span className="text-base font-bold text-white tracking-tight">TAEF Monitor</span>
                  <span className="text-[10px] font-mono font-semibold px-2 py-0.5 rounded-full bg-amber-500/10 text-amber-400 border border-amber-500/20">
                    PORT 8082
                  </span>
                  <span className="text-[10px] px-2 py-0.5 rounded-full bg-neutral-800 text-neutral-400 border border-neutral-700">
                    Role: {session.role}
                  </span>
                </div>
                <p className="text-[11px] text-neutral-400">
                  Trust-Adaptive Evidence Fusion &bull; Standalone Middleware Console
                </p>
              </div>
            </div>

            {/* Tenant Selector & Live Controls */}
            <div className="flex flex-wrap items-center gap-3">
              {/* Multi-Tenant Selector */}
              <div className="flex items-center gap-1.5 bg-neutral-950 border border-neutral-800 rounded-xl px-3 py-1.5 text-xs">
                <Server className="h-3.5 w-3.5 text-neutral-400" />
                <span className="text-neutral-500 text-[11px]">Tenant:</span>
                <select
                  value={selectedAppId}
                  onChange={(e) => {
                    setSelectedAppId(e.target.value);
                    setPage(0);
                  }}
                  className="bg-transparent text-amber-300 font-mono font-semibold outline-none cursor-pointer"
                >
                  {apps.map((a) => (
                    <option key={a.appId} value={a.appId} className="bg-neutral-900 text-white font-mono">
                      {a.name} ({a.appId}) [{a.totalTransactions} txs]
                    </option>
                  ))}
                </select>
              </div>

              {/* Status Indicator */}
              <div className="flex items-center gap-1.5 text-xs text-neutral-400">
                <span className={`inline-block h-2 w-2 rounded-full ${error ? "bg-rose-500 animate-ping" : "bg-emerald-500 animate-pulse"}`} />
                <span className="hidden sm:inline">{error ? "Error" : "Connected"}</span>
              </div>

              {/* Auto Poll Toggle */}
              <button
                type="button"
                onClick={() => setAutoRefresh((v) => !v)}
                className={`text-xs px-2.5 py-1.5 rounded-lg font-medium border transition cursor-pointer ${
                  autoRefresh
                    ? "bg-amber-500/10 border-amber-500/30 text-amber-300 hover:bg-amber-500/20"
                    : "bg-neutral-800 border-neutral-700 text-neutral-400 hover:bg-neutral-700"
                }`}
              >
                Auto: {autoRefresh ? "5s ON" : "PAUSED"}
              </button>

              {/* Refresh Button */}
              <button
                type="button"
                onClick={loadTenantData}
                disabled={loading}
                className="inline-flex items-center gap-1.5 text-xs px-3 py-1.5 rounded-lg font-semibold bg-neutral-800 hover:bg-neutral-700 border border-neutral-700 text-neutral-200 transition cursor-pointer"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${loading ? "animate-spin text-amber-400" : ""}`} />
                <span>Refresh</span>
              </button>

              {/* Logout Button */}
              <button
                type="button"
                onClick={handleLogout}
                title="Log out of TAEF Dashboard"
                className="p-1.5 rounded-lg bg-neutral-800 hover:bg-neutral-700 border border-neutral-700 text-neutral-400 hover:text-white transition cursor-pointer"
              >
                <LogOut className="h-4 w-4" />
              </button>
            </div>
          </div>
        </div>
      </header>

      {/* Main Content Area */}
      <main className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 pt-8 space-y-8">
        {/* Error Alert */}
        {error && (
          <div className="rounded-xl border border-rose-800/80 bg-rose-950/40 p-4 text-xs text-rose-200 flex items-start gap-3 shadow-lg">
            <AlertCircle className="h-5 w-5 text-rose-400 shrink-0 mt-0.5" />
            <div className="space-y-1">
              <p className="font-semibold text-rose-300">TAEF Middleware Communication Error</p>
              <p className="text-rose-300/80">{error}</p>
              <p className="text-neutral-400 pt-1">
                Ensure <code className="text-neutral-200">taef-server</code> is running on port 8080 and that your session credentials are valid.
              </p>
            </div>
          </div>
        )}

        {/* Selected Application Header Info */}
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 p-4 rounded-xl border border-neutral-800 bg-neutral-900/60">
          <div>
            <div className="text-xs text-neutral-400">Currently Monitoring Application:</div>
            <div className="text-lg font-bold text-white flex items-center gap-2">
              <span>{apps.find((a) => a.appId === selectedAppId)?.name || selectedAppId}</span>
              <code className="text-xs text-amber-300 font-mono px-2 py-0.5 rounded bg-amber-500/10 border border-amber-500/20">
                {selectedAppId}
              </code>
            </div>
          </div>

          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setShowParticipants((v) => !v)}
              className="text-xs px-3 py-1.5 rounded-lg border border-neutral-700 bg-neutral-800 hover:bg-neutral-700 text-neutral-300 transition flex items-center gap-1.5 cursor-pointer"
            >
              <Sliders className="h-3.5 w-3.5 text-amber-400" />
              <span>{showParticipants ? "Hide Participants" : `View Participants (${participants.length})`}</span>
            </button>
            {lastUpdated && (
              <span className="text-[11px] text-neutral-500">
                Last checked: {lastUpdated.toLocaleTimeString()}
              </span>
            )}
          </div>
        </div>

        {/* Collapsible Registered Participants Section */}
        {showParticipants && (
          <div className="rounded-xl border border-neutral-800 bg-neutral-900/40 p-5 space-y-3 animate-fade-in">
            <div className="flex items-center gap-2">
              <Database className="h-4 w-4 text-amber-400" />
              <h3 className="text-sm font-semibold text-white">Registered Participant Adapters for {selectedAppId}</h3>
            </div>
            {participants.length === 0 ? (
              <p className="text-xs text-neutral-500">No participants registered for this tenant yet.</p>
            ) : (
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                {participants.map((p) => (
                  <div key={p.participantId} className="p-3 rounded-lg border border-neutral-800 bg-neutral-950 text-xs space-y-1.5">
                    <div className="flex items-center justify-between">
                      <span className="font-mono font-bold text-amber-300">{p.participantId}</span>
                      <span className="text-[10px] px-1.5 py-0.5 rounded bg-neutral-800 text-neutral-300 font-mono">
                        Reliability: {p.initialReliability}
                      </span>
                    </div>
                    <div className="text-neutral-400 text-[11px] font-mono break-all">
                      Base URL: <span className="text-neutral-200">{p.baseUrl}</span>
                    </div>
                    <div className="text-neutral-400 text-[11px] font-mono">
                      Query Path: <span className="text-neutral-200">{p.statusQueryPath}</span> &bull; Timeout: <span className="text-neutral-200">{p.timeoutMs}ms</span>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {/* Top Metric Cards */}
        <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-6 gap-4">
          {/* Total Transactions */}
          <div className="rounded-xl border border-neutral-800 bg-neutral-900/60 p-4 shadow-sm hover:border-neutral-700 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-neutral-400 uppercase tracking-wider">Total</span>
              <Database className="h-4 w-4 text-neutral-500" />
            </div>
            <div className="mt-2 text-2xl font-bold text-white tracking-tight">
              {loading && !overview ? "—" : overview?.totalTransactions ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-neutral-500">Registered with TAEF</div>
          </div>

          {/* Completed */}
          <div className="rounded-xl border border-emerald-900/40 bg-emerald-950/20 p-4 shadow-sm hover:border-emerald-800/60 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-emerald-400 uppercase tracking-wider">Completed</span>
              <CheckCircle2 className="h-4 w-4 text-emerald-400" />
            </div>
            <div className="mt-2 text-2xl font-bold text-emerald-300 tracking-tight">
              {loading && !overview ? "—" : overview?.recoveredCompletedCount ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-emerald-400/80">Confirmed &amp; verified</div>
          </div>

          {/* In-Doubt / Waiting */}
          <div className="rounded-xl border border-blue-900/40 bg-blue-950/20 p-4 shadow-sm hover:border-blue-800/60 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-blue-400 uppercase tracking-wider">In Doubt</span>
              <Clock className="h-4 w-4 text-blue-400" />
            </div>
            <div className="mt-2 text-2xl font-bold text-blue-300 tracking-tight">
              {loading && !overview ? "—" : overview?.waitingCount ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-blue-400/80">Awaiting evidence / retry</div>
          </div>

          {/* Compensated */}
          <div className="rounded-xl border border-amber-900/40 bg-amber-950/20 p-4 shadow-sm hover:border-amber-800/60 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-amber-400 uppercase tracking-wider">Compensated</span>
              <Scale className="h-4 w-4 text-amber-400" />
            </div>
            <div className="mt-2 text-2xl font-bold text-amber-300 tracking-tight">
              {loading && !overview ? "—" : overview?.recoveredCompensatedCount ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-amber-400/80">Safely rolled back</div>
          </div>

          {/* Manual Escalations */}
          <div className="rounded-xl border border-rose-900/40 bg-rose-950/20 p-4 shadow-sm hover:border-rose-800/60 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-rose-400 uppercase tracking-wider">Escalated</span>
              <ShieldAlert className="h-4 w-4 text-rose-400" />
            </div>
            <div className="mt-2 text-2xl font-bold text-rose-300 tracking-tight">
              {loading && !overview ? "—" : overview?.manualEscalationCount ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-rose-400/80">Conflicting evidence review</div>
          </div>

          {/* Running */}
          <div className="rounded-xl border border-sky-900/40 bg-sky-950/20 p-4 shadow-sm hover:border-sky-800/60 transition">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium text-sky-400 uppercase tracking-wider">Running</span>
              <Activity className="h-4 w-4 text-sky-400" />
            </div>
            <div className="mt-2 text-2xl font-bold text-sky-300 tracking-tight">
              {loading && !overview ? "—" : overview?.runningCount ?? 0}
            </div>
            <div className="mt-1 text-[11px] text-sky-400/80">Active in flight</div>
          </div>
        </div>

        {/* State Breakdown Visual Distribution Bar */}
        <div className="rounded-xl border border-neutral-800 bg-neutral-900/60 p-5 shadow-sm space-y-3">
          <div className="flex items-center justify-between text-xs text-neutral-400">
            <div className="flex items-center gap-2 font-medium text-neutral-200">
              <Layers className="h-4 w-4 text-amber-400" />
              <span>Transaction State Distribution</span>
            </div>
            <span>{totalTxs} total distributed transactions</span>
          </div>

          <div className="h-3 w-full bg-neutral-800 rounded-full overflow-hidden flex">
            {totalTxs === 0 ? (
              <div className="h-full w-full bg-neutral-800" />
            ) : (
              statesList.map((st) => {
                if (st.count === 0) return null;
                const pct = Math.max(1, (st.count / totalTxs) * 100);
                return (
                  <div
                    key={st.key}
                    style={{ width: `${pct}%` }}
                    className={`${st.color} transition-all duration-500`}
                    title={`${st.label}: ${st.count} (${((st.count / totalTxs) * 100).toFixed(1)}%)`}
                  />
                );
              })
            )}
          </div>

          <div className="flex flex-wrap items-center gap-x-5 gap-y-2 pt-1 text-xs">
            {statesList.map((st) => (
              <div key={st.key} className="flex items-center gap-1.5">
                <span className={`h-2.5 w-2.5 rounded-full ${st.color}`} />
                <span className="text-neutral-300">{st.label}:</span>
                <span className="font-semibold text-white">{st.count}</span>
                {totalTxs > 0 && (
                  <span className="text-[10px] text-neutral-500 font-mono">
                    ({((st.count / totalTxs) * 100).toFixed(0)}%)
                  </span>
                )}
              </div>
            ))}
          </div>
        </div>

        {/* Transactions Table Section */}
        <div className="rounded-xl border border-neutral-800 bg-neutral-900/60 overflow-hidden shadow-sm">
          {/* Controls Bar */}
          <div className="p-4 border-b border-neutral-800 flex flex-col md:flex-row md:items-center md:justify-between gap-4">
            <div className="relative flex-1 max-w-md">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-500" />
              <input
                type="search"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search by Transaction UUID or External Order Ref…"
                className="w-full rounded-xl border border-neutral-700 bg-neutral-950 py-2 pl-9 pr-3 text-xs text-white placeholder-neutral-500 outline-none focus:border-amber-400 focus:ring-1 focus:ring-amber-400"
              />
            </div>

            {/* Filter Pills */}
            <div className="flex flex-wrap items-center gap-1.5">
              {[
                { key: "ALL", label: "All" },
                { key: "COMPLETED", label: "Completed" },
                { key: "IN_DOUBT", label: "In Doubt" },
                { key: "VERIFIED_SUCCESS", label: "Pending confirmation" },
                { key: "VERIFIED_FAILURE", label: "Pending compensation" },
                { key: "MANUAL_ESCALATION", label: "Escalated" },
                { key: "COMPENSATED", label: "Compensated" },
                { key: "RUNNING", label: "Running" },
              ].map((f) => (
                <button
                  key={f.key}
                  type="button"
                  onClick={() => {
                    setStateFilter(f.key);
                    setPage(0);
                  }}
                  className={`px-3 py-1.5 rounded-lg text-xs font-medium transition cursor-pointer ${
                    stateFilter === f.key
                      ? "bg-amber-500 text-neutral-950 font-semibold shadow-xs"
                      : "bg-neutral-800 text-neutral-300 hover:bg-neutral-700 hover:text-white"
                  }`}
                >
                  {f.label}
                </button>
              ))}
            </div>
          </div>

          {/* Table */}
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs text-neutral-300">
              <thead className="bg-neutral-950/80 text-[11px] uppercase tracking-wider text-neutral-400 border-b border-neutral-800">
                <tr>
                  <th scope="col" className="px-4 py-3.5">Transaction ID</th>
                  <th scope="col" className="px-4 py-3.5">External Order</th>
                  <th scope="col" className="px-4 py-3.5">Tenant</th>
                  <th scope="col" className="px-4 py-3.5">Current State</th>
                  <th scope="col" className="px-4 py-3.5">Recovery Status</th>
                  <th scope="col" className="px-4 py-3.5">Retries</th>
                  <th scope="col" className="px-4 py-3.5">Timestamp</th>
                  <th scope="col" className="px-4 py-3.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-neutral-800/60">
                {loading && (!txPage || txPage.transactions.length === 0) ? (
                  <tr>
                    <td colSpan={8} className="px-4 py-12 text-center text-neutral-400">
                      <div className="inline-flex items-center gap-2">
                        <RefreshCw className="h-4 w-4 animate-spin text-amber-400" />
                        <span>Querying transactions from TAEF database…</span>
                      </div>
                    </td>
                  </tr>
                ) : !txPage?.transactions || txPage.transactions.length === 0 ? (
                  <tr>
                    <td colSpan={8} className="px-4 py-12 text-center text-neutral-400">
                      <div className="max-w-sm mx-auto space-y-2">
                        <Database className="h-8 w-8 text-neutral-600 mx-auto" />
                        <p className="font-semibold text-neutral-300">No transactions found</p>
                        <p className="text-xs text-neutral-500">
                          {debouncedSearch || stateFilter !== "ALL"
                            ? "Try broadening your search or filter."
                            : `No transactions registered under tenant ${selectedAppId} yet.`}
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  txPage.transactions.map((tx) => {
                    const stColor = STATE_COLORS[tx.currentState] || STATE_COLORS.CREATED;
                    return (
                      <tr key={tx.transactionId} className="hover:bg-neutral-800/40 transition">
                        <td className="px-4 py-3.5 font-mono text-[11px] text-neutral-300">
                          <div className="flex items-center gap-1.5">
                            <span title={tx.transactionId}>
                              {tx.transactionId.substring(0, 8)}…{tx.transactionId.substring(tx.transactionId.length - 4)}
                            </span>
                            <button
                              type="button"
                              onClick={() => copyToClipboard(tx.transactionId, tx.transactionId)}
                              title="Copy transaction UUID"
                              className="text-neutral-500 hover:text-neutral-300 cursor-pointer"
                            >
                              {copiedId === tx.transactionId ? (
                                <Check className="h-3 w-3 text-emerald-400" />
                              ) : (
                                <Copy className="h-3 w-3" />
                              )}
                            </button>
                          </div>
                        </td>
                        <td className="px-4 py-3.5 font-medium text-white font-mono">
                          {tx.orderId}
                        </td>
                        <td className="px-4 py-3.5 font-mono text-[11px] text-amber-300/80">
                          {tx.appId}
                        </td>
                        <td className="px-4 py-3.5">
                          <span className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-semibold border ${stColor.bg} ${stColor.text} ${stColor.border}`}>
                            <span className={`h-1.5 w-1.5 rounded-full ${stColor.dot}`} />
                            {tx.currentState}
                          </span>
                        </td>
                        <td className="px-4 py-3.5 font-medium text-neutral-300">
                          {tx.recoveryStatus}
                        </td>
                        <td className="px-4 py-3.5">
                          {tx.retryCount > 0 ? (
                            <span className="inline-flex items-center px-1.5 py-0.5 rounded text-[11px] font-semibold bg-amber-950 text-amber-300 border border-amber-800">
                              {tx.retryCount}
                            </span>
                          ) : (
                            <span className="text-neutral-500">0</span>
                          )}
                        </td>
                        <td className="px-4 py-3.5 text-neutral-400 text-[11px]">
                          <div>{new Date(tx.createdAt).toLocaleDateString()}</div>
                          <div className="text-[10px] text-neutral-500">{new Date(tx.createdAt).toLocaleTimeString()}</div>
                        </td>
                        <td className="px-4 py-3.5 text-right">
                          <button
                            type="button"
                            onClick={() => openInspectModal(tx.transactionId)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-semibold bg-amber-500/10 hover:bg-amber-500/20 text-amber-300 border border-amber-500/30 transition shadow-xs cursor-pointer"
                          >
                            <Sliders className="h-3 w-3" />
                            <span>Audit &amp; Fusion</span>
                          </button>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination Controls */}
          {txPage && txPage.totalPages > 1 && (
            <div className="px-4 py-3 border-t border-neutral-800 flex items-center justify-between text-xs text-neutral-400">
              <div>
                Showing page <span className="font-semibold text-white">{txPage.page + 1}</span> of{" "}
                <span className="font-semibold text-white">{txPage.totalPages}</span> ({txPage.totalElements} records)
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  disabled={!txPage.hasPrevious}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                  className="px-2.5 py-1 rounded-lg border border-neutral-700 bg-neutral-800 text-neutral-300 hover:bg-neutral-700 disabled:opacity-40 disabled:pointer-events-none transition flex items-center gap-1 cursor-pointer"
                >
                  <ChevronLeft className="h-3.5 w-3.5" />
                  <span>Prev</span>
                </button>
                <button
                  type="button"
                  disabled={!txPage.hasNext}
                  onClick={() => setPage((p) => p + 1)}
                  className="px-2.5 py-1 rounded-lg border border-neutral-700 bg-neutral-800 text-neutral-300 hover:bg-neutral-700 disabled:opacity-40 disabled:pointer-events-none transition flex items-center gap-1 cursor-pointer"
                >
                  <span>Next</span>
                  <ChevronRight className="h-3.5 w-3.5" />
                </button>
              </div>
            </div>
          )}
        </div>
      </main>

      {/* INSPECTION MODAL */}
      {inspectTxId && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
          <div className="relative w-full max-w-4xl max-h-[90vh] bg-neutral-900 border border-neutral-800 rounded-2xl shadow-2xl flex flex-col overflow-hidden">
            {/* Modal Header */}
            <div className="px-6 py-4 border-b border-neutral-800 flex items-center justify-between bg-neutral-950">
              <div className="space-y-0.5">
                <div className="flex items-center gap-2">
                  <span className="text-xs font-semibold text-amber-400 uppercase tracking-wider">
                    Transaction Audit &amp; Fusion Inspection
                  </span>
                  <span className="font-mono text-xs text-neutral-400">
                    ID: {inspectTxId}
                  </span>
                  <button
                    type="button"
                    onClick={() => copyToClipboard(inspectTxId, "modal-id")}
                    className="text-neutral-500 hover:text-neutral-300 cursor-pointer"
                  >
                    {copiedId === "modal-id" ? <Check className="h-3 w-3 text-emerald-400" /> : <Copy className="h-3 w-3" />}
                  </button>
                </div>
                <h3 className="text-lg font-bold text-white flex items-center gap-2">
                  <span>Order: {auditData?.transaction.orderId || "Loading…"}</span>
                  {auditData?.transaction.status && (
                    <span className="text-xs px-2 py-0.5 rounded-full bg-neutral-800 text-neutral-200 border border-neutral-700 font-mono">
                      State: {auditData.transaction.status}
                    </span>
                  )}
                </h3>
              </div>

              <button
                type="button"
                onClick={() => setInspectTxId(null)}
                className="h-8 w-8 rounded-full bg-neutral-800 text-neutral-400 hover:text-white hover:bg-neutral-700 grid place-items-center transition cursor-pointer"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            {/* Modal Tabs */}
            <div className="px-6 border-b border-neutral-800 flex gap-4 bg-neutral-950/60 text-xs font-medium text-neutral-400">
              <button
                type="button"
                onClick={() => setActiveModalTab("fusion")}
                className={`py-3 border-b-2 transition flex items-center gap-1.5 cursor-pointer ${
                  activeModalTab === "fusion"
                    ? "border-amber-400 text-amber-400 font-semibold"
                    : "border-transparent hover:text-neutral-200"
                }`}
              >
                <Sliders className="h-4 w-4" />
                <span>Evidence Fusion &amp; Decisions</span>
              </button>

              <button
                type="button"
                onClick={() => setActiveModalTab("evidence")}
                className={`py-3 border-b-2 transition flex items-center gap-1.5 cursor-pointer ${
                  activeModalTab === "evidence"
                    ? "border-amber-400 text-amber-400 font-semibold"
                    : "border-transparent hover:text-neutral-200"
                }`}
              >
                <Database className="h-4 w-4" />
                <span>Participant Evidence Records</span>
              </button>

              <button
                type="button"
                onClick={() => setActiveModalTab("timeline")}
                className={`py-3 border-b-2 transition flex items-center gap-1.5 cursor-pointer ${
                  activeModalTab === "timeline"
                    ? "border-amber-400 text-amber-400 font-semibold"
                    : "border-transparent hover:text-neutral-200"
                }`}
              >
                <Clock className="h-4 w-4" />
                <span>Chronological Audit Timeline</span>
              </button>
            </div>

            {/* Modal Body */}
            <div className="p-6 overflow-y-auto space-y-6 flex-1 text-sm text-neutral-300">
              {auditLoading ? (
                <div className="py-16 text-center text-neutral-400 space-y-2">
                  <RefreshCw className="h-6 w-6 animate-spin text-amber-400 mx-auto" />
                  <p>Fetching full audit trail and evidence fusion snapshots from TAEF…</p>
                </div>
              ) : auditError ? (
                <div className="p-4 rounded-xl border border-rose-800 bg-rose-950/30 text-rose-300 text-xs">
                  {auditError}
                </div>
              ) : !auditData ? (
                <div className="py-12 text-center text-neutral-500">No audit data available</div>
              ) : (
                <>
                  {/* TAB 1: EVIDENCE FUSION & DECISIONS */}
                  {activeModalTab === "fusion" && (
                    <div className="space-y-6">
                      {/* Fusion Snapshot */}
                      <div className="rounded-xl border border-neutral-800 bg-neutral-950/60 p-5 space-y-4">
                        <div className="flex items-center justify-between">
                          <div className="flex items-center gap-2">
                            <Scale className="h-4 w-4 text-amber-400" />
                            <h4 className="font-semibold text-white text-sm">Dempster-Shafer Trust-Adaptive Fusion</h4>
                          </div>
                          <span className="text-[11px] px-2 py-0.5 rounded bg-amber-500/10 text-amber-300 border border-amber-500/20 font-mono">
                            {auditData.latestFusion?.evidenceCount ?? 0} evidence observations
                          </span>
                        </div>

                        {auditData.latestFusion && auditData.latestFusion.available ? (
                          <div className="space-y-4">
                            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                              <div className="p-3.5 rounded-xl bg-neutral-900 border border-neutral-800">
                                <span className="text-xs text-neutral-400">Decided Outcome State</span>
                                <div className="mt-1 text-lg font-bold text-white">
                                  {auditData.latestFusion.decidedState || "INCONCLUSIVE"}
                                </div>
                              </div>

                              <div className="p-3.5 rounded-xl bg-neutral-900 border border-neutral-800">
                                <div className="flex items-center justify-between text-xs text-neutral-400">
                                  <span>Current decision confidence</span>
                                  <span className="font-mono font-bold text-amber-300">
                                    {auditData.latestFusion.confidence != null
                                      ? `${(auditData.latestFusion.confidence * 100).toFixed(1)}%`
                                      : "—"}
                                  </span>
                                </div>
                                <div className="mt-2 h-2 w-full bg-neutral-800 rounded-full overflow-hidden">
                                  <div
                                    className="h-full bg-amber-400 rounded-full"
                                    style={{
                                      width: `${Math.min(100, Math.max(0, (auditData.latestFusion.confidence ?? 0) * 100))}%`,
                                    }}
                                  />
                                </div>
                              </div>
                            </div>

                            {/* Scores by State */}
                            {auditData.latestFusion.scoresByState && (
                              <div className="space-y-2">
                                <p className="text-xs font-medium text-neutral-400">Relative support by state</p>
                                <p className="text-xs text-neutral-400">
                                  Confidence can be lower than support when reports are old or less reliable.
                                  This view recalculates scores when the audit loads.
                                </p>
                                <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
                                  {Object.entries(auditData.latestFusion.scoresByState).map(([state, score]) => (
                                    <div key={state} className="p-2.5 rounded-lg bg-neutral-900 border border-neutral-800 flex items-center justify-between text-xs">
                                      <span className="font-mono text-neutral-300">{state}</span>
                                      <span className="font-mono font-semibold text-white">
                                        {(score * 100).toFixed(2)}%
                                      </span>
                                    </div>
                                  ))}
                                </div>
                              </div>
                            )}

                            <p className="text-[11px] text-neutral-400 italic">
                              &bull; {auditData.latestFusion.message}
                            </p>
                          </div>
                        ) : (
                          <p className="text-xs text-neutral-400">
                            No evidence fusion snapshot recorded yet. In-progress transactions evaluate on demand.
                          </p>
                        )}
                      </div>

                      {/* Decision Snapshot */}
                      <div className="rounded-xl border border-neutral-800 bg-neutral-950/60 p-5 space-y-4">
                        <div className="flex items-center justify-between">
                          <div className="flex items-center gap-2">
                            <ShieldCheck className="h-4 w-4 text-emerald-400" />
                            <h4 className="font-semibold text-white text-sm">Autonomous Recovery Decision</h4>
                          </div>
                          {auditData.latestDecision?.decision && (
                            <span className="text-[11px] font-bold px-2 py-0.5 rounded bg-emerald-500/10 text-emerald-300 border border-emerald-500/20 font-mono">
                              ACTION: {auditData.latestDecision.decision}
                            </span>
                          )}
                        </div>

                        {auditData.latestDecision && auditData.latestDecision.available ? (
                          <div className="space-y-3">
                            <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                              <div className="p-3 rounded-xl bg-neutral-900 border border-neutral-800">
                                <span className="text-[11px] text-neutral-400">Decision</span>
                                <div className="text-base font-bold text-white mt-0.5 font-mono">
                                  {auditData.latestDecision.decision}
                                </div>
                              </div>

                              <div className="p-3 rounded-xl bg-neutral-900 border border-neutral-800">
                                <span className="text-[11px] text-neutral-400">Applied Threshold</span>
                                <div className="text-base font-bold text-amber-300 mt-0.5 font-mono">
                                  {auditData.latestDecision.appliedThreshold != null
                                    ? auditData.latestDecision.appliedThreshold.toFixed(2)
                                    : "—"}
                                </div>
                              </div>

                              <div className="p-3 rounded-xl bg-neutral-900 border border-neutral-800">
                                <span className="text-[11px] text-neutral-400">Requires More Evidence</span>
                                <div className="text-base font-bold mt-0.5">
                                  {auditData.latestDecision.requiresMoreEvidence ? (
                                    <span className="text-amber-400">YES (WAIT)</span>
                                  ) : (
                                    <span className="text-emerald-400">NO</span>
                                  )}
                                </div>
                              </div>
                            </div>

                            <div className="p-3 rounded-xl bg-neutral-900 border border-neutral-800 text-xs">
                              <span className="text-neutral-400">Recovery Rationale:</span>
                              <p className="text-neutral-200 mt-0.5 font-mono text-[11px]">
                                {auditData.latestDecision.reason}
                              </p>
                            </div>
                          </div>
                        ) : (
                          <p className="text-xs text-neutral-400">
                            No autonomous recovery decision triggered yet.
                          </p>
                        )}
                      </div>

                      {!!auditData.recoveryActions?.length && (
                        <section className="rounded-xl border border-neutral-800 bg-neutral-950/60 p-5 space-y-3">
                          <h3 className="text-sm font-medium text-white">Participant acknowledgements</h3>
                          {auditData.recoveryActions.map(item => (
                            <div key={item.participantId} className="flex justify-between gap-3 text-xs">
                              <div className="min-w-0 break-words">
                                <div className="text-neutral-200">{item.participantId} · {item.action}</div>
                                <div className="mt-1 text-neutral-400">
                                  {item.attempts} {item.attempts === 1 ? 'attempt' : 'attempts'}
                                  {item.lastHttpStatus != null && <> · HTTP {item.lastHttpStatus}</>}
                                </div>
                              </div>
                              <span className={item.acknowledgedAt ? 'text-emerald-400' : 'text-amber-300'}>
                                {item.acknowledgedAt ? 'Acknowledged' : 'Unconfirmed'}
                              </span>
                            </div>
                          ))}
                        </section>
                      )}

                      {/* Resource Reservations */}
                      <div className="rounded-xl border border-neutral-800 bg-neutral-950/60 p-5 space-y-3">
                        <div className="flex items-center gap-2">
                          <Database className="h-4 w-4 text-blue-400" />
                          <h4 className="font-semibold text-white text-sm">Resource Reservations &amp; Distributed Locks</h4>
                        </div>

                        {!auditData.reservations || auditData.reservations.length === 0 ? (
                          <p className="text-xs text-neutral-400">No resource reservations recorded for this transaction.</p>
                        ) : (
                          <div className="divide-y divide-neutral-800">
                            {auditData.reservations.map((r, i) => (
                              <div key={i} className="py-2.5 flex items-center justify-between text-xs">
                                <div>
                                  <span className="font-mono font-medium text-white">{r.resourceId}</span>
                                  <div className="text-[10px] text-neutral-500">
                                    Reserved: {new Date(r.reservedAt).toLocaleTimeString()}
                                  </div>
                                </div>
                                <span className={`px-2 py-0.5 rounded text-[10px] font-semibold font-mono ${
                                  r.status === "COMMITTED"
                                    ? "bg-emerald-950 text-emerald-300 border border-emerald-800"
                                    : r.status === "RELEASED"
                                    ? "bg-amber-950 text-amber-300 border border-amber-800"
                                    : "bg-blue-950 text-blue-300 border border-blue-800"
                                }`}>
                                  {r.status}
                                </span>
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                    </div>
                  )}

                  {/* TAB 2: PARTICIPANT EVIDENCE */}
                  {activeModalTab === "evidence" && (
                    <div className="space-y-4">
                      {auditData.timeline.filter((e) => e.eventType === "EVIDENCE_OBSERVED").length === 0 ? (
                        <div className="py-12 text-center text-neutral-500 space-y-2">
                          <Database className="h-8 w-8 mx-auto text-neutral-600" />
                          <p className="font-semibold text-neutral-300">No participant evidence observations recorded</p>
                          <p className="text-xs text-neutral-500">
                            Participant status queries are captured during in-doubt recovery evaluations.
                          </p>
                        </div>
                      ) : (
                        auditData.timeline
                          .filter((e) => e.eventType === "EVIDENCE_OBSERVED")
                          .map((entry, index) => {
                            const details = entry.details || {};
                            return (
                              <div
                                key={index}
                                className="rounded-xl border border-neutral-800 bg-neutral-950/60 p-4 space-y-2.5 shadow-xs"
                              >
                                <div className="flex items-center justify-between">
                                  <div className="flex items-center gap-2">
                                    <span className="font-mono text-xs font-bold text-amber-300">
                                      {String(details.participantId || details.sourceId || "Participant")}
                                    </span>
                                    <span className="text-[10px] text-neutral-500">&bull; {new Date(entry.timestamp).toLocaleTimeString()}</span>
                                  </div>
                                  <span className={`px-2 py-0.5 rounded text-[10px] font-mono font-bold ${
                                    details.reportedState === "SUCCESS"
                                      ? "bg-emerald-950 text-emerald-300 border border-emerald-800"
                                      : details.reportedState === "FAILURE"
                                      ? "bg-amber-950 text-amber-300 border border-amber-800"
                                      : "bg-rose-950 text-rose-300 border border-rose-800"
                                  }`}>
                                    {String(details.reportedState || "UNKNOWN")}
                                  </span>
                                </div>

                                <p className="text-xs text-neutral-300">{entry.description}</p>

                                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 pt-1 text-[11px]">
                                  <div className="p-2 rounded-lg bg-neutral-900 border border-neutral-800">
                                    <span className="text-neutral-500">Reliability / Weight:</span>
                                    <div className="font-mono font-semibold text-white">
                                      {details.participantConfidence != null || details.reliabilityAtCapture != null
                                        ? Number(details.participantConfidence ?? details.reliabilityAtCapture).toFixed(2)
                                        : "—"}
                                    </div>
                                  </div>

                                  <div className="p-2 rounded-lg bg-neutral-900 border border-neutral-800">
                                    <span className="text-neutral-500">Response Latency:</span>
                                    <div className="font-mono font-semibold text-white">
                                      {details.responseTimeMs != null ? `${details.responseTimeMs} ms` : "—"}
                                    </div>
                                  </div>

                                  <div className="p-2 rounded-lg bg-neutral-900 border border-neutral-800">
                                    <span className="text-neutral-500">Sync Status:</span>
                                    <div className="font-mono font-semibold text-white">
                                      {details.synchronized != null ? String(details.synchronized) : "VERIFIED"}
                                    </div>
                                  </div>

                                  <div className="p-2 rounded-lg bg-neutral-900 border border-neutral-800">
                                    <span className="text-neutral-500">Observation Index:</span>
                                    <div className="font-mono font-semibold text-neutral-400">
                                      #{index + 1}
                                    </div>
                                  </div>
                                </div>
                              </div>
                            );
                          })
                      )}
                    </div>
                  )}

                  {/* TAB 3: CHRONOLOGICAL AUDIT TIMELINE */}
                  {activeModalTab === "timeline" && (
                    <div className="space-y-4">
                      <div className="relative pl-6 space-y-6 before:absolute before:left-2.5 before:top-2 before:bottom-2 before:w-0.5 before:bg-neutral-800">
                        {auditData.timeline.map((event, idx) => {
                          const isCreated = event.eventType === "TRANSACTION_CREATED";
                          const isSuccess = event.eventType === "STATE_TRANSITION" && event.details?.toState === "COMPLETED";
                          const isFailure = event.eventType === "STATE_TRANSITION" && event.details?.toState === "COMPENSATED";
                          const isEscalation = event.eventType === "STATE_TRANSITION" && event.details?.toState === "MANUAL_ESCALATION";

                          return (
                            <div key={idx} className="relative group">
                              <span className={`absolute -left-[19px] top-1.5 h-3 w-3 rounded-full border-2 border-neutral-900 ${
                                isSuccess
                                  ? "bg-emerald-400"
                                  : isFailure
                                  ? "bg-amber-400"
                                  : isEscalation
                                  ? "bg-rose-400"
                                  : isCreated
                                  ? "bg-sky-400"
                                  : "bg-neutral-500"
                              }`} />

                              <div className="rounded-xl border border-neutral-800/80 bg-neutral-950/60 p-3.5 space-y-1.5 hover:border-neutral-700 transition">
                                <div className="flex items-center justify-between text-xs">
                                  <div className="flex items-center gap-2">
                                    <span className="font-mono font-bold text-white text-[11px]">
                                      {event.eventType}
                                    </span>
                                    <span className="text-[10px] px-1.5 py-0.2 rounded bg-neutral-800 text-neutral-400 font-mono">
                                      {event.category}
                                    </span>
                                  </div>
                                  <span className="text-[10px] text-neutral-500 font-mono">
                                    {new Date(event.timestamp).toLocaleTimeString()}
                                  </span>
                                </div>

                                <p className="text-xs text-neutral-300">{event.description}</p>

                                {event.details && Object.keys(event.details).length > 0 && (
                                  <div className="mt-2 text-[10px] font-mono bg-neutral-900/90 rounded-lg p-2 text-neutral-400 overflow-x-auto border border-neutral-800">
                                    <pre>{JSON.stringify(event.details, null, 2)}</pre>
                                  </div>
                                )}
                              </div>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  )}
                </>
              )}
            </div>

            {/* Modal Footer */}
            <div className="px-6 py-3 border-t border-neutral-800 bg-neutral-950 flex items-center justify-between text-xs text-neutral-400">
              <span>Scoped Tenant: <strong className="text-amber-300 font-mono">{selectedAppId}</strong></span>
              <button
                type="button"
                onClick={() => setInspectTxId(null)}
                className="px-4 py-1.5 rounded-lg bg-neutral-800 hover:bg-neutral-700 text-neutral-200 font-semibold transition cursor-pointer"
              >
                Close
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

