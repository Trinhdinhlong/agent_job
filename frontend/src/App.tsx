import { useEffect, useState } from "react";
import { AuthConfig, clearAuth, loadAuth, saveAuth, verifyAuth } from "./api/client";
import { JobsPage } from "./pages/JobsPage";
import { CollectorsPage } from "./pages/CollectorsPage";
import { GoalPlannerPage } from "./pages/GoalPlannerPage";
import { PolicyStudioPage } from "./pages/PolicyStudioPage";
import { AuditLogsPage } from "./pages/AuditLogsPage";
import { DeliveryPage } from "./pages/DeliveryPage";

type Tab = "jobs" | "collectors" | "goals" | "policy" | "audit" | "delivery";

const NAV_ITEMS: { id: Tab; label: string }[] = [
  { id: "jobs", label: "Jobs Triage" },
  { id: "collectors", label: "Collectors & KPI" },
  { id: "goals", label: "Goal Planner" },
  { id: "policy", label: "Policy & YAML Diff" },
  { id: "audit", label: "Audit & Ops" },
  { id: "delivery", label: "Delivery Workspaces" }
];

export default function App() {
  const [tab, setTab] = useState<Tab>("jobs");
  const [auth, setAuth] = useState<AuthConfig | null>(() => loadAuth());

  // Login form state
  const [mode, setMode] = useState<"basic" | "apikey">("basic");
  const [username, setUsername] = useState("admin");
  const [password, setPassword] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [role, setRole] = useState<AuthConfig["role"]>("OWNER");
  const [tenantId, setTenantId] = useState("1");
  const [apiBaseUrl, setApiBaseUrl] = useState(() => loadAuth()?.apiBaseUrl || "");
  const [loginErr, setLoginErr] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    const onUnauth = () => {
      clearAuth();
      setAuth(null);
    };
    window.addEventListener("copilot:unauthorized", onUnauth);
    return () => window.removeEventListener("copilot:unauthorized", onUnauth);
  }, []);

  const handleLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoginErr(null);
    setSubmitting(true);
    const cfg: AuthConfig = {
      mode,
      username: username.trim(),
      password,
      apiKey: apiKey.trim(),
      role,
      tenantId: tenantId.trim() || "1",
      apiBaseUrl: apiBaseUrl.trim()
    };
    try {
      await verifyAuth(cfg);
      saveAuth(cfg);
      setAuth(cfg);
    } catch (err: unknown) {
      setLoginErr(err instanceof Error ? err.message : String(err));
    } finally {
      setSubmitting(false);
    }
  };

  const handleLogout = () => {
    clearAuth();
    setAuth(null);
    setPassword("");
    setApiKey("");
    setLoginErr(null);
  };

  if (!auth) {
    return (
      <div className="login-shell">
        <form className="login-card" onSubmit={handleLogin}>
          <div>
            <h1 className="login-title">Co-pilot Control Plane</h1>
            <p className="login-sub">Human-in-the-Loop Operations</p>
          </div>

          {loginErr && <div className="alert alert-err" style={{ marginBottom: 0 }}>{loginErr}</div>}

          <div className="field-group">
            <label className="field-label">Backend API URL</label>
            <input
              value={apiBaseUrl}
              onChange={(e) => setApiBaseUrl(e.target.value)}
              placeholder="https://<service>.onrender.com hoặc http://localhost:8080"
            />
          </div>

          <div className="field-group">
            <label className="field-label">Phương thức xác thực</label>
            <select value={mode} onChange={(e) => setMode(e.target.value as "basic" | "apikey")}>
              <option value="basic">HTTP Basic Auth (Username / Password)</option>
              <option value="apikey">X-Admin-Key</option>
            </select>
          </div>

          {mode === "basic" ? (
            <>
              <div className="field-group">
                <label className="field-label">Username</label>
                <input
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="admin"
                  required
                />
              </div>
              <div className="field-group">
                <label className="field-label">Password</label>
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="ADMIN_PASSWORD"
                  required
                />
              </div>
            </>
          ) : (
            <div className="field-group">
              <label className="field-label">Admin API Key</label>
              <input
                type="password"
                value={apiKey}
                onChange={(e) => setApiKey(e.target.value)}
                placeholder="ADMIN_API_KEY"
                required
              />
            </div>
          )}

          <div className="row">
            <div className="field-group" style={{ flex: 1 }}>
              <label className="field-label">Role</label>
              <select value={role} onChange={(e) => setRole(e.target.value as AuthConfig["role"])}>
                <option value="OWNER">OWNER</option>
                <option value="ADMIN">ADMIN</option>
                <option value="OPERATOR">OPERATOR</option>
                <option value="VIEWER">VIEWER</option>
              </select>
            </div>
            <div className="field-group" style={{ width: 110 }}>
              <label className="field-label">Tenant ID</label>
              <input value={tenantId} onChange={(e) => setTenantId(e.target.value)} placeholder="1" />
            </div>
          </div>

          <button type="submit" className="btn btn-primary" disabled={submitting} style={{ padding: "9px 14px" }}>
            {submitting ? "Đang xác thực..." : "Đăng nhập"}
          </button>

          <div className="login-hint">
            Backend chạy local: điền <code>http://localhost:8080</code> (hoặc mở trực tiếp <code>http://localhost:3000</code>).<br />
            Backend trên Render: điền <code>https://&lt;service&gt;.onrender.com</code> và thông tin <code>ADMIN_USERNAME</code> / <code>ADMIN_PASSWORD</code>.
          </div>
        </form>
      </div>
    );
  }

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="brand-title">Co-pilot Agent</div>
        <div className="brand-sub">Control Plane</div>

        {NAV_ITEMS.map((item) => (
          <button
            key={item.id}
            className={`nav-btn ${tab === item.id ? "active" : ""}`}
            onClick={() => setTab(item.id)}
          >
            {item.label}
          </button>
        ))}

        <div style={{ marginTop: "auto", paddingTop: 14, borderTop: "1px solid var(--border)" }}>
          <div className="muted" style={{ marginBottom: 8, padding: "0 4px" }}>
            Tenant #{auth.tenantId} / {auth.role}
          </div>
          <button className="btn btn-sm" style={{ width: "100%" }} onClick={handleLogout}>
            Đăng xuất
          </button>
        </div>
      </aside>

      <main className="main">
        {tab === "jobs" && <JobsPage />}
        {tab === "collectors" && <CollectorsPage />}
        {tab === "goals" && <GoalPlannerPage />}
        {tab === "policy" && <PolicyStudioPage />}
        {tab === "audit" && <AuditLogsPage />}
        {tab === "delivery" && <DeliveryPage />}
      </main>
    </div>
  );
}
