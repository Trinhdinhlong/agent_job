export interface AuthConfig {
  mode: "basic" | "apikey";
  username?: string;
  password?: string;
  apiKey?: string;
  role: "OWNER" | "ADMIN" | "OPERATOR" | "VIEWER";
  tenantId: string;
  apiBaseUrl?: string;
}

const STORAGE_KEY = "copilot_react_auth";

export function loadAuth(): AuthConfig | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as AuthConfig) : null;
  } catch {
    return null;
  }
}

export function saveAuth(cfg: AuthConfig): void {
  sessionStorage.setItem(STORAGE_KEY, JSON.stringify(cfg));
}

export function clearAuth(): void {
  sessionStorage.removeItem(STORAGE_KEY);
}

function buildHeaders(auth: AuthConfig | null, extra?: Record<string, string>): Record<string, string> {
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    ...(extra || {})
  };
  if (auth) {
    if (auth.mode === "apikey" && auth.apiKey) {
      headers["X-Admin-Key"] = auth.apiKey;
    } else if (auth.mode === "basic" && auth.username) {
      headers["Authorization"] = "Basic " + btoa(`${auth.username}:${auth.password ?? ""}`);
    }
    if (auth.role) headers["X-Admin-Role"] = auth.role;
    if (auth.tenantId) headers["X-Tenant-Id"] = auth.tenantId;
  }
  return headers;
}

export async function verifyAuth(cfg: AuthConfig): Promise<void> {
  const base = (cfg.apiBaseUrl || "").replace(/\/+$/, "");
  const isVercelHost = typeof window !== "undefined" && window.location.hostname.endsWith("vercel.app");
  if (isVercelHost && !base) {
    throw new Error("Cần nhập Backend URL (vd: https://<service>.onrender.com hoặc http://localhost:8080).");
  }
  let resp: Response;
  try {
    resp = await fetch(`${base}/api/admin/kpi-summary?days=1`, {
      method: "GET",
      headers: buildHeaders(cfg)
    });
  } catch {
    throw new Error("Không kết nối được Backend URL. Kiểm tra server đã chạy và đã cấu hình CORS_ALLOWED_ORIGINS.");
  }

  if (resp.status === 401 || resp.status === 403) {
    throw new Error("Sai tài khoản, mật khẩu hoặc X-Admin-Key.");
  }
  const contentType = resp.headers.get("content-type") || "";
  if (!contentType.includes("application/json")) {
    throw new Error("Backend URL trả về HTML thay vì JSON. Hãy kiểm tra lại địa chỉ API Backend.");
  }
  if (!resp.ok) {
    throw new Error(`Backend trả lỗi HTTP ${resp.status}.`);
  }
}

export async function apiFetch<T>(url: string, options: RequestInit = {}): Promise<T> {
  const auth = loadAuth();
  const headers = buildHeaders(auth, options.headers as Record<string, string> | undefined);

  const base = (auth?.apiBaseUrl || "").replace(/\/+$/, "");
  const fullUrl = url.startsWith("http") ? url : `${base}${url}`;
  const resp = await fetch(fullUrl, { ...options, headers });
  if (resp.status === 401) {
    window.dispatchEvent(new CustomEvent("copilot:unauthorized"));
    throw new Error("Phiên đăng nhập hết hạn (401). Vui lòng đăng nhập lại.");
  }
  if (resp.status === 204) return undefined as T;

  const contentType = resp.headers.get("content-type") || "";
  if (!resp.ok) {
    const text = await resp.text();
    throw new Error(text || `HTTP ${resp.status}`);
  }
  if (!contentType.includes("application/json")) {
    throw new Error("API trả về dữ liệu không phải JSON. Kiểm tra lại Backend URL.");
  }
  return (await resp.json()) as T;
}
