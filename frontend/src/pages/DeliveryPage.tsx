import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface Milestone {
  id: number;
  title: string;
  acceptanceCriteria?: string;
  status: string;
  dueDate?: string;
}

interface WorkspaceItem {
  workspace: {
    id: number;
    job: { id: number; title: string };
    localPath: string;
    workspaceStatus: string;
    deliveryNotes?: string;
  };
  milestones: Milestone[];
}

export function DeliveryPage() {
  const [items, setItems] = useState<WorkspaceItem[]>([]);
  const [newTitle, setNewTitle] = useState<Record<number, string>>({});
  const [notes, setNotes] = useState<Record<number, string>>({});
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      const data = await apiFetch<WorkspaceItem[]>("/api/admin/delivery/workspaces");
      setItems(data);
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const tickDone = async (milestoneId: number) => {
    await apiFetch(`/api/admin/delivery/milestones/${milestoneId}`, {
      method: "PATCH",
      body: JSON.stringify({ status: "DONE" })
    });
    await load();
  };

  const addMilestone = async (jobId: number) => {
    const title = (newTitle[jobId] || "").trim();
    if (!title) return;
    try {
      await apiFetch(`/api/admin/delivery/workspaces/${jobId}/milestones`, {
        method: "POST",
        body: JSON.stringify({ title, acceptanceCriteria: "Đạt kiểm thử và demo" })
      });
      setNewTitle((prev) => ({ ...prev, [jobId]: "" }));
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const updateWorkspace = async (jobId: number, workspaceStatus: string) => {
    try {
      await apiFetch(`/api/admin/delivery/workspaces/${jobId}`, {
        method: "PATCH",
        body: JSON.stringify({ workspaceStatus, deliveryNotes: notes[jobId] })
      });
      setMsg({ type: "ok", text: `Đã cập nhật dự án #${jobId} -> ${workspaceStatus}` });
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const copyHandoff = async (jobId: number) => {
    try {
      const res = await apiFetch<{ summaryText: string; guardrailPassed: boolean }>(`/api/admin/delivery/workspaces/${jobId}/handoff-summary`);
      await navigator.clipboard.writeText(res.summaryText);
      setMsg({
        type: res.guardrailPassed ? "ok" : "err",
        text: `Đã sao chép bản tóm tắt bàn giao #${jobId} (Kiểm tra liên hệ: ${res.guardrailPassed ? "ĐẠT" : "CẢNH BÁO"})`
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  return (
    <div>
      <h1>Bàn giao dự án</h1>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      {items.map(({ workspace: ws, milestones }) => {
        const done = milestones.filter((m) => m.status === "DONE").length;
        const pct = milestones.length === 0 ? 0 : Math.round((done * 1000) / milestones.length) / 10;
        return (
          <div className="card" key={ws.id}>
            <div className="between">
              <h3>Dự án #{ws.job.id}: {ws.job.title}</h3>
              <div className="row">
                <span className="badge badge-info">{ws.workspaceStatus === "COMPLETED" ? "Hoàn thành" : ws.workspaceStatus === "IN_REVIEW" ? "Đang nghiệm thu" : "Đang làm"}</span>
                <button className="btn btn-sm" onClick={() => void copyHandoff(ws.job.id)}>Sao chép tóm tắt bàn giao</button>
              </div>
            </div>
            <div className="muted">Thư mục: <code>{ws.localPath}</code> | Tiến độ: <b>{pct}%</b> ({done}/{milestones.length})</div>
            <div className="progress-bar"><div className="progress-fill" style={{ width: `${pct}%` }} /></div>

            <div className="row" style={{ margin: "10px 0" }}>
              <input
                style={{ flex: 1 }}
                placeholder="Ghi chú bàn giao (tự động lọc số điện thoại/email)..."
                value={notes[ws.job.id] ?? ws.deliveryNotes ?? ""}
                onChange={(e) => setNotes((p) => ({ ...p, [ws.job.id]: e.target.value }))}
              />
              <button className="btn btn-sm" onClick={() => void updateWorkspace(ws.job.id, "IN_REVIEW")}>Chuyển nghiệm thu</button>
              <button className="btn btn-sm btn-primary" onClick={() => void updateWorkspace(ws.job.id, "COMPLETED")}>Hoàn tất dự án</button>
            </div>

            <table className="table">
              <thead><tr><th>Mốc công việc</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
              <tbody>
                {milestones.map((m) => (
                  <tr key={m.id}>
                    <td>{m.title}</td>
                    <td><span className={`badge ${m.status === "DONE" ? "badge-ok" : "badge-info"}`}>{m.status === "DONE" ? "Hoàn thành" : "Chưa xong"}</span></td>
                    <td>
                      {m.status !== "DONE" && (
                        <button className="btn btn-sm btn-primary" onClick={() => void tickDone(m.id)}>Đánh dấu xong</button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>

            <div className="row" style={{ marginTop: 10 }}>
              <input
                placeholder="Thêm mốc công việc mới..."
                value={newTitle[ws.job.id] || ""}
                onChange={(e) => setNewTitle((p) => ({ ...p, [ws.job.id]: e.target.value }))}
              />
              <button className="btn btn-sm" onClick={() => void addMilestone(ws.job.id)}>+ Thêm mốc</button>
            </div>
          </div>
        );
      })}
      {items.length === 0 && <div className="card muted">Chưa có dự án bàn giao nào. Vào mục Duyệt công việc để khởi tạo.</div>}
    </div>
  );
}
