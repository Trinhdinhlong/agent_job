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

export async function apiFetch<T>(url: string, options: RequestInit = {}): Promise<T> {
  const auth = loadAuth();
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    ...(options.headers as Record<string, string> | undefined)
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

  const base = (auth?.apiBaseUrl || "").replace(/\/+$/, "");
  const fullUrl = url.startsWith("http") ? url : `${base}${url}`;
  const resp = await fetch(fullUrl, { ...options, headers });
  if (resp.status === 401) {
    window.dispatchEvent(new CustomEvent("copilot:unauthorized"));
    throw new Error("Unauthorized (401) — vui lòng đăng nhập lại");
  }
  if (!resp.ok) {
    const text = await resp.text();
    throw new Error(text || `HTTP ${resp.status}`);
  }
  if (resp.status === 204) return undefined as T;
  return (await resp.json()) as T;
}
