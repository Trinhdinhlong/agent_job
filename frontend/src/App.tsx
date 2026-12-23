import { useEffect, useState } from "react";
import { AuthConfig, clearAuth, loadAuth, saveAuth } from "./api/client";
import { JobsPage } from "./pages/JobsPage";
import { CollectorsPage } from "./pages/CollectorsPage";
import { GoalPlannerPage } from "./pages/GoalPlannerPage";
import { PolicyStudioPage } from "./pages/PolicyStudioPage";
import { AuditLogsPage } from "./pages/AuditLogsPage";
import { DeliveryPage } from "./pages/DeliveryPage";

type Tab = "jobs" | "collectors" | "goals" | "policy" | "audit" | "delivery";

export default function App() {
  const [tab, setTab] = useState<Tab>("jobs");
  const [auth, setAuth] = useState<AuthConfig | null>(() => loadAuth());
  const [showLogin, setShowLogin] = useState<boolean>(() => !loadAuth());

  // Login form fields
  const [mode, setMode] = useState<"basic" | "apikey">("basic");
  const [username, setUsername] = useState("admin");
  const [password, setPassword] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [role, setRole] = useState<AuthConfig["role"]>("OWNER");
  const [tenantId, setTenantId] = useState("1");
  const [apiBaseUrl, setApiBaseUrl] = useState("");

  useEffect(() => {
    const onUnauth = () => setShowLogin(true);
    window.addEventListener("copilot:unauthorized", onUnauth);
    return () => window.removeEventListener("copilot:unauthorized", onUnauth);
  }, []);

  const handleLogin = (e: React.FormEvent) => {
    e.preventDefault();
    const cfg: AuthConfig = { mode, username, password, apiKey, role, tenantId, apiBaseUrl: apiBaseUrl.trim() };
    saveAuth(cfg);
    setAuth(cfg);
    setShowLogin(false);
  };

  const handleLogout = () => {
    clearAuth();
    setAuth(null);
    setShowLogin(true);
  };

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="brand-title">🤖 Co-pilot Agent</div>
        <div className="brand-sub">React Control Plane • Human-in-the-Loop</div>

        <button className={`nav-btn ${tab === "jobs" ? "active" : ""}`} onClick={() => setTab("jobs")}>
          📋 Jobs Triage
        </button>
        <button className={`nav-btn ${tab === "collectors" ? "active" : ""}`} onClick={() => setTab("collectors")}>
          📡 Collectors &amp; KPI
        </button>
        <button className={`nav-btn ${tab === "goals" ? "active" : ""}`} onClick={() => setTab("goals")}>
          🎯 /goal Planner
        </button>
        <button className={`nav-btn ${tab === "policy" ? "active" : ""}`} onClick={() => setTab("policy")}>
          🧠 Policy &amp; YAML Diff
        </button>
        <button className={`nav-btn ${tab === "audit" ? "active" : ""}`} onClick={() => setTab("audit")}>
          🛡 Audit &amp; Ops
        </button>
        <button className={`nav-btn ${tab === "delivery" ? "active" : ""}`} onClick={() => setTab("delivery")}>
          📦 Delivery Workspaces
        </button>

        <div style={{ marginTop: "auto", paddingTop: 16, borderTop: "1px solid var(--border)" }}>
          <div className="muted" style={{ marginBottom: 8 }}>
            Tenant #{auth?.tenantId ?? "1"} • Role: <b>{auth?.role ?? "-"}</b>
          </div>
          <button className="btn btn-sm" style={{ width: "100%" }} onClick={handleLogout}>
            🔐 Đổi tài khoản / Logout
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

      {showLogin && (
        <div className="modal-backdrop">
          <form className="modal-card" onSubmit={handleLogin}>
            <h3>🔐 Đăng nhập Control Plane</h3>
            <select value={mode} onChange={(e) => setMode(e.target.value as "basic" | "apikey")}>
              <option value="basic">HTTP Basic Auth</option>
              <option value="apikey">X-Admin-Key</option>
            </select>
            {mode === "basic" ? (
              <>
                <input value={username} onChange={(e) => setUsername(e.target.value)} placeholder="Username" required />
                <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Password" required />
              </>
            ) : (
              <input type="password" value={apiKey} onChange={(e) => setApiKey(e.target.value)} placeholder="X-Admin-Key" required />
            )}
            <div className="row">
              <select value={role} onChange={(e) => setRole(e.target.value as AuthConfig["role"])}>
                <option value="OWNER">OWNER</option>
                <option value="ADMIN">ADMIN</option>
                <option value="OPERATOR">OPERATOR</option>
                <option value="VIEWER">VIEWER</option>
              </select>
              <input value={tenantId} onChange={(e) => setTenantId(e.target.value)} placeholder="Tenant ID" style={{ width: 100 }} />
            </div>
            <input
              value={apiBaseUrl}
              onChange={(e) => setApiBaseUrl(e.target.value)}
              placeholder="Backend URL (để trống nếu cùng domain, vd: https://xxx.onrender.com)"
            />
            <button type="submit" className="btn btn-primary">Đăng nhập</button>
          </form>
        </div>
      )}
    </div>
  );
}
