import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface ConfigVersion {
  id: number;
  versionNumber: number;
  status: string;
  contentYaml: string;
  contentSha256: string;
  changeSummary: string;
  rollbackFromId?: number;
  createdBy: string;
  approvedBy?: string;
}

function buildLineDiff(fromYaml: string, toYaml: string) {
  const a = (fromYaml || "").replace(/\r\n/g, "\n").split("\n");
  const b = (toYaml || "").replace(/\r\n/g, "\n").split("\n");
  const max = Math.max(a.length, b.length);
  const lines: { type: "same" | "del" | "add"; text: string }[] = [];
  for (let i = 0; i < max; i++) {
    if (a[i] !== undefined && a[i] === b[i]) {
      lines.push({ type: "same", text: "  " + a[i] });
    } else {
      if (a[i] !== undefined) lines.push({ type: "del", text: "- " + a[i] });
      if (b[i] !== undefined) lines.push({ type: "add", text: "+ " + b[i] });
    }
  }
  return lines;
}

export function PolicyStudioPage() {
  const [versions, setVersions] = useState<ConfigVersion[]>([]);
  const [kwAdd, setKwAdd] = useState("");
  const [minBudget, setMinBudget] = useState("");
  const [notifyTh, setNotifyTh] = useState("");
  const [draftTh, setDraftTh] = useState("");
  const [summary, setSummary] = useState("");
  const [fromId, setFromId] = useState<string>("");
  const [toId, setToId] = useState<string>("");
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      const list = await apiFetch<ConfigVersion[]>("/api/admin/policy/versions");
      setVersions(list);
      if (list.length >= 2 && !fromId && !toId) {
        setFromId(String(list[1].id));
        setToId(String(list[0].id));
      } else if (list.length === 1 && !fromId) {
        setFromId(String(list[0].id));
        setToId(String(list[0].id));
      }
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const createDraft = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      const body: Record<string, unknown> = {
        blacklisted_keywords_add: kwAdd.split(",").map((s) => s.trim()).filter(Boolean),
        change_summary: summary
      };
      if (minBudget) body.min_budget_vnd = Number(minBudget);
      if (notifyTh) body.score_threshold_notify = Number(notifyTh);
      if (draftTh) body.score_threshold_draft = Number(draftTh);
      await apiFetch("/api/admin/policy/drafts/week2", { method: "POST", body: JSON.stringify(body) });
      setSummary("");
      setKwAdd("");
      setMsg({ type: "ok", text: "Đã tạo bản nháp cấu hình mới (chưa kích hoạt)." });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const approveActivate = async (v: ConfigVersion) => {
    if (!confirm(`Duyệt & kích hoạt phiên bản v${v.versionNumber}? (Hệ thống sẽ chạy kiểm thử an toàn bắt buộc)`)) return;
    try {
      const res = await apiFetch<{ version_number: number; evalGuardrailPassRate: number }>(
        `/api/admin/policy/versions/${v.id}/approve-activate`,
        { method: "POST" }
      );
      setMsg({ type: "ok", text: `Đã kích hoạt v${res.version_number} (An toàn đạt ${res.evalGuardrailPassRate}%).` });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const rollback = async (v: ConfigVersion) => {
    if (!confirm(`Khôi phục về phiên bản v${v.versionNumber}?`)) return;
    try {
      const res = await apiFetch<ConfigVersion>(`/api/admin/policy/rollback/${v.id}`, {
        method: "POST",
        body: JSON.stringify({ reason: `Khôi phục về v${v.versionNumber} từ giao diện Web` })
      });
      setMsg({ type: "ok", text: `Khôi phục thành công -> đang dùng v${res.versionNumber}.` });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const runEval = async () => {
    try {
      const res = await apiFetch<{ id: number; guardrailPassRate: number; decisionAccuracy: number }>("/api/admin/eval-run", { method: "POST" });
      setMsg({ type: "ok", text: `Kiểm thử #${res.id}: An toàn=${res.guardrailPassRate}%, Độ chính xác=${res.decisionAccuracy}%` });
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const fromVer = versions.find((v) => String(v.id) === fromId);
  const toVer = versions.find((v) => String(v.id) === toId);
  const diffLines = fromVer && toVer ? buildLineDiff(fromVer.contentYaml, toVer.contentYaml) : [];

  return (
    <div>
      <div className="between" style={{ marginBottom: 16 }}>
        <h1 style={{ margin: 0 }}>Hồ sơ kỹ năng &amp; Cấu hình</h1>
        <button className="btn btn-primary" onClick={() => void runEval()}>Chạy kiểm thử bộ mẫu</button>
      </div>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      <form className="card row" onSubmit={createDraft}>
        <input value={kwAdd} onChange={(e) => setKwAdd(e.target.value)} placeholder="Từ khóa loại trừ (vd: wordpress,wix)" />
        <input type="number" value={minBudget} onChange={(e) => setMinBudget(e.target.value)} placeholder="Ngân sách tối thiểu (VNĐ)" style={{ width: 170 }} />
        <input type="number" value={notifyTh} onChange={(e) => setNotifyTh(e.target.value)} placeholder="Ngưỡng báo (0-100)" style={{ width: 145 }} />
        <input type="number" value={draftTh} onChange={(e) => setDraftTh(e.target.value)} placeholder="Ngưỡng soạn (0-100)" style={{ width: 145 }} />
        <input value={summary} onChange={(e) => setSummary(e.target.value)} placeholder="Tóm tắt thay đổi" required style={{ flex: 1 }} />
        <button type="submit" className="btn btn-primary">Tạo bản nháp</button>
      </form>

      <div className="card">
        <h3>Lịch sử phiên bản cấu hình</h3>
        <table className="table">
          <thead>
            <tr><th>Phiên bản</th><th>Trạng thái</th><th>Mã SHA-256</th><th>Tóm tắt</th><th>Người tạo</th><th>Thao tác</th></tr>
          </thead>
          <tbody>
            {versions.map((v) => (
              <tr key={v.id}>
                <td>v{v.versionNumber}</td>
                <td><span className={`badge ${v.status === "ACTIVE" ? "badge-ok" : "badge-info"}`}>{v.status === "ACTIVE" ? "Đang dùng" : v.status === "DRAFT" ? "Bản nháp" : v.status}</span></td>
                <td><code>{v.contentSha256?.slice(0, 12)}...</code></td>
                <td>{v.changeSummary}</td>
                <td><code>{v.createdBy}</code></td>
                <td>
                  {v.status === "DRAFT" && (
                    <button className="btn btn-sm btn-primary" onClick={() => void approveActivate(v)}>Duyệt &amp; Kích hoạt</button>
                  )}
                  {(v.status === "SUPERSEDED" || v.status === "ROLLED_BACK") && (
                    <button className="btn btn-sm" onClick={() => void rollback(v)}>Khôi phục</button>
                  )}
                  {v.status === "ACTIVE" && <span className="muted">Đang hoạt động</span>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {versions.length > 0 && (
        <div className="card">
          <div className="between">
            <h3>So sánh thay đổi cấu hình (YAML)</h3>
            <div className="row">
              <select value={fromId} onChange={(e) => setFromId(e.target.value)}>
                {versions.map((v) => <option key={v.id} value={v.id}>v{v.versionNumber} ({v.status})</option>)}
              </select>
              <span className="muted">-&gt;</span>
              <select value={toId} onChange={(e) => setToId(e.target.value)}>
                {versions.map((v) => <option key={v.id} value={v.id}>v{v.versionNumber} ({v.status})</option>)}
              </select>
            </div>
          </div>
          <pre className="pre">
            {diffLines.map((l, idx) => (
              <div key={idx} className={l.type === "add" ? "diff-add" : l.type === "del" ? "diff-del" : ""}>
                {l.text}
              </div>
            ))}
          </pre>
        </div>
      )}
    </div>
  );
}
