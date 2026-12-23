import { useEffect, useState } from "react";
import { AuthConfig, clearAuth, loadAuth, saveAuth, verifyAuth } from "./api/client";
import { ChatPage } from "./pages/ChatPage";
import { JobsPage } from "./pages/JobsPage";
import { CollectorsPage } from "./pages/CollectorsPage";
import { GoalPlannerPage } from "./pages/GoalPlannerPage";
import { PolicyStudioPage } from "./pages/PolicyStudioPage";
import { AuditLogsPage } from "./pages/AuditLogsPage";
import { DeliveryPage } from "./pages/DeliveryPage";

type Tab = "chat" | "jobs" | "collectors" | "goals" | "policy" | "audit" | "delivery";

const NAV_ITEMS: { id: Tab; label: string }[] = [
  { id: "chat", label: "Trò chuyện Trợ lý" },
  { id: "jobs", label: "Duyệt công việc" },
  { id: "collectors", label: "Bộ quét & Chỉ số" },
  { id: "goals", label: "Mục tiêu tìm việc" },
  { id: "policy", label: "Hồ sơ kỹ năng & Cấu hình" },
  { id: "audit", label: "Nhật ký & Vận hành" },
  { id: "delivery", label: "Bàn giao dự án" }
];

function defaultApiBaseUrl(): string {
  const saved = loadAuth()?.apiBaseUrl;
  if (saved) return saved;
  const envBase = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim();
  if (envBase) return envBase;
  if (typeof window !== "undefined" && window.location.hostname.endsWith("vercel.app")) {
    return "http://localhost:8080";
  }
  return "";
}

export default function App() {
  const [tab, setTab] = useState<Tab>("chat");
  const [auth, setAuth] = useState<AuthConfig | null>(() => loadAuth());

  const [mode, setMode] = useState<"basic" | "apikey">("basic");
  const [username, setUsername] = useState("admin");
  const [password, setPassword] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [role, setRole] = useState<AuthConfig["role"]>("OWNER");
  const [tenantId, setTenantId] = useState("1");
  const [apiBaseUrl, setApiBaseUrl] = useState<string>(() => defaultApiBaseUrl());
  const [showAdvanced, setShowAdvanced] = useState(false);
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
            <h1 className="login-title">Trợ lý Freelance</h1>
            <p className="login-sub">Đăng nhập bảng điều khiển</p>
          </div>

          {loginErr && <div className="alert alert-err" style={{ marginBottom: 0 }}>{loginErr}</div>}

          {mode === "basic" ? (
            <>
              <div className="field-group">
                <label className="field-label">Tài khoản</label>
                <input
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="admin"
                  autoComplete="username"
                  required
                />
              </div>
              <div className="field-group">
                <label className="field-label">Mật khẩu</label>
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="Nhập mật khẩu"
                  autoComplete="current-password"
                  required
                />
              </div>
            </>
          ) : (
            <div className="field-group">
              <label className="field-label">Khóa API quản trị</label>
              <input
                type="password"
                value={apiKey}
                onChange={(e) => setApiKey(e.target.value)}
                placeholder="Nhập khóa API"
                required
              />
            </div>
          )}

          <button type="submit" className="btn btn-primary" disabled={submitting} style={{ padding: "9px 14px" }}>
            {submitting ? "Đang đăng nhập..." : "Đăng nhập"}
          </button>

          <button
            type="button"
            className="muted-toggle"
            onClick={() => setShowAdvanced((v) => !v)}
          >
            {showAdvanced ? "Ẩn tùy chọn kết nối" : "Tùy chọn kết nối (Máy chủ / Khóa API / Quyền)"}
          </button>

          {showAdvanced && (
            <div className="advanced-box">
              <div className="field-group">
                <label className="field-label">Địa chỉ máy chủ (Backend URL)</label>
                <input
                  value={apiBaseUrl}
                  onChange={(e) => setApiBaseUrl(e.target.value)}
                  placeholder="http://localhost:8080 hoặc https://xxx.onrender.com"
                />
              </div>

              <div className="field-group">
                <label className="field-label">Kiểu đăng nhập</label>
                <select value={mode} onChange={(e) => setMode(e.target.value as "basic" | "apikey")}>
                  <option value="basic">Tài khoản &amp; Mật khẩu</option>
                  <option value="apikey">Khóa API</option>
                </select>
              </div>

              <div className="row">
                <div className="field-group" style={{ flex: 1 }}>
                  <label className="field-label">Quyền hạn</label>
                  <select value={role} onChange={(e) => setRole(e.target.value as AuthConfig["role"])}>
                    <option value="OWNER">Chủ sở hữu (OWNER)</option>
                    <option value="ADMIN">Quản trị (ADMIN)</option>
                    <option value="OPERATOR">Vận hành (OPERATOR)</option>
                    <option value="VIEWER">Chỉ xem (VIEWER)</option>
                  </select>
                </div>
                <div className="field-group" style={{ width: 96 }}>
                  <label className="field-label">Mã Tenant</label>
                  <input value={tenantId} onChange={(e) => setTenantId(e.target.value)} placeholder="1" />
                </div>
              </div>
            </div>
          )}
        </form>
      </div>
    );
  }

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="brand-title">Trợ lý Freelance</div>
        <div className="brand-sub">Bảng điều khiển</div>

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
            Không gian #{auth.tenantId} · {auth.role}
          </div>
          <button className="btn btn-sm" style={{ width: "100%" }} onClick={handleLogout}>
            Đăng xuất
          </button>
        </div>
      </aside>

      <main className="main">
        {tab === "chat" && <ChatPage />}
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
