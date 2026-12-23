import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface AuditLog {
  id: number;
  actor: string;
  actorType: string;
  action: string;
  targetType: string;
  targetId: string;
  beforeHash?: string;
  afterHash?: string;
  beforeJson?: string;
  afterJson?: string;
  details?: string;
  createdAt: string;
}

export function AuditLogsPage() {
  const [logs, setLogs] = useState<AuditLog[]>([]);
  const [action, setAction] = useState("");
  const [actorFilter, setActorFilter] = useState("");
  const [secretName, setSecretName] = useState("ADMIN_API_KEY");
  const [secretVal, setSecretVal] = useState("");
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      const qs = new URLSearchParams({ size: "40" });
      if (action) qs.set("action", action);
      const data = await apiFetch<{ content: AuditLog[] }>(`/api/admin/audit-logs?${qs.toString()}`);
      setLogs(data.content);
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const runRetentionDryRun = async () => {
    try {
      const res = await apiFetch<{ prunedRawHtmlFiles: number; prunedInactiveJobDescriptions: number; archivedAuditRows: number }>(
        "/api/admin/ops/retention-run?dryRun=true",
        { method: "POST" }
      );
      setMsg({
        type: "ok",
        text: `Retention DRY-RUN: rawHtml=${res.prunedRawHtmlFiles}, inactiveJobs=${res.prunedInactiveJobDescriptions}, archiveAudit=${res.archivedAuditRows}`
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const rotateSecret = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!confirm(`Xác nhận xoay vòng ${secretName} không downtime?`)) return;
    try {
      const res = await apiFetch<{ secretName: string; newFingerprintPrefix: string }>("/api/admin/ops/rotate-secret", {
        method: "POST",
        body: JSON.stringify({ secretName, newValue: secretVal })
      });
      setSecretVal("");
      setMsg({ type: "ok", text: `Rotated ${res.secretName} (fingerprint=${res.newFingerprintPrefix}...)` });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const visible = logs.filter((l) => !actorFilter || l.actor.toLowerCase().includes(actorFilter.toLowerCase()));

  return (
    <div>
      <h1>Audit &amp; Ops</h1>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      <div className="grid-2">
        <div className="card">
          <h3>Data Retention (Dry-Run)</h3>
          <p className="muted">Kiểm tra số bản ghi quá hạn (không xóa audit_logs, không chạm job active).</p>
          <button className="btn" onClick={() => void runRetentionDryRun()}>Chạy Retention Dry-Run</button>
        </div>

        <form className="card" onSubmit={rotateSecret}>
          <h3>Zero-Downtime Secret Rotation</h3>
          <div className="row">
            <select value={secretName} onChange={(e) => setSecretName(e.target.value)}>
              <option value="ADMIN_API_KEY">ADMIN_API_KEY (Dual-Key)</option>
              <option value="LLM_API_KEY">LLM_API_KEY</option>
              <option value="TELEGRAM_BOT_TOKEN">TELEGRAM_BOT_TOKEN</option>
            </select>
            <input type="password" value={secretVal} onChange={(e) => setSecretVal(e.target.value)} placeholder="New secret (>=8 chars)" required />
            <button type="submit" className="btn btn-danger">Rotate</button>
          </div>
        </form>
      </div>

      <div className="card row">
        <input value={action} onChange={(e) => setAction(e.target.value)} placeholder="Action (VD: POLICY_ROLLBACK)" />
        <input value={actorFilter} onChange={(e) => setActorFilter(e.target.value)} placeholder="Actor" />
        <button className="btn btn-primary" onClick={() => void load()}>Lọc</button>
      </div>

      <div className="card">
        <table className="table">
          <thead>
            <tr><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>before_hash / after_hash</th><th>Masked Details</th></tr>
          </thead>
          <tbody>
            {visible.map((a) => (
              <tr key={a.id}>
                <td className="muted">{a.createdAt}</td>
                <td><code>{a.actor}</code><div className="muted">{a.actorType}</div></td>
                <td><span className="badge badge-info">{a.action}</span></td>
                <td>{a.targetType} #{a.targetId}</td>
                <td>
                  <div className="muted">B: <code>{a.beforeHash ? a.beforeHash.slice(0, 10) + "..." : "-"}</code></div>
                  <div className="muted">A: <code>{a.afterHash ? a.afterHash.slice(0, 10) + "..." : "-"}</code></div>
                </td>
                <td><pre className="pre">{a.details}</pre></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
