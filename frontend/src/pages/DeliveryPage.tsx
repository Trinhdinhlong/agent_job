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

interface WorkerState {
  allowed: boolean;
  delegationMode?: string;
  activeJobId: number | null;
  jobQueue?: number[];
  status: string;
  pausedReason?: string | null;
  pausedMilestoneId?: number | null;
  approvalType?: string | null;
  approvalTarget?: string | null;
  approvalReason?: string | null;
  approvalDecision?: string | null;
  lastLog?: string;
  lastHeartbeatAt?: string | null;
}

export function DeliveryPage() {
  const [items, setItems] = useState<WorkspaceItem[]>([]);
  const [worker, setWorker] = useState<WorkerState | null>(null);
  const [resumeNote, setResumeNote] = useState("");
  const [newTitle, setNewTitle] = useState<Record<number, string>>({});
  const [notes, setNotes] = useState<Record<number, string>>({});
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      const [data, st] = await Promise.all([
        apiFetch<WorkspaceItem[]>("/api/admin/delivery/workspaces"),
        apiFetch<WorkerState>("/api/admin/delivery-worker/state").catch(() => null)
      ]);
      setItems(data);
      if (st) setWorker(st);
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
    const timer = setInterval(() => {
      void apiFetch<WorkerState>("/api/admin/delivery-worker/state")
        .then((st) => setWorker(st))
        .catch(() => {});
    }, 5000);
    return () => clearInterval(timer);
  }, []);

  const delegateComputer = async (autoSequential: boolean, preferredJobId?: number) => {
    try {
      const st = await apiFetch<WorkerState>("/api/admin/delivery-worker/delegate", {
        method: "POST",
        body: JSON.stringify({ autoSequential, preferredJobId })
      });
      setWorker(st);
      setMsg({
        type: "ok",
        text: st.activeJobId
          ? `Đã nhượng quyền máy tính (chạy tuần tự, không song song): bắt đầu dự án #${st.activeJobId}${(st.jobQueue?.length ?? 0) > 0 ? `, kế tiếp: ${st.jobQueue?.map((id) => `#${id}`).join(" -> ")}` : ""}.`
          : "Đã nhượng quyền máy tính. Hiện chưa có dự án nào còn đầu việc dở."
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const toggleWorkerPermission = async (enable: boolean) => {
    try {
      const st = await apiFetch<WorkerState>("/api/admin/delivery-worker/permission", {
        method: "POST",
        body: JSON.stringify({ allowed: enable })
      });
      setWorker(st);
      setMsg({
        type: "ok",
        text: enable
          ? "Đã bật quyền cho Agent tự làm việc trong thư mục dự án (workspaces/)."
          : "Đã tắt quyền Agent tự làm việc trên máy."
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const runJobWithWorker = async (jobId: number) => {
    try {
      const st = await apiFetch<WorkerState>(`/api/admin/delivery-worker/run/${jobId}`, { method: "POST" });
      setWorker(st);
      setMsg({ type: "ok", text: `Đã giao dự án #${jobId} cho Local Delivery Worker chạy trong sandbox.` });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const resumeWorker = async () => {
    try {
      const st = await apiFetch<WorkerState>("/api/admin/delivery-worker/resume", {
        method: "POST",
        body: JSON.stringify({ note: resumeNote.trim() || undefined })
      });
      setWorker(st);
      setResumeNote("");
      setMsg({ type: "ok", text: "Đã gửi lệnh tiếp tục cho Local Delivery Worker." });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const decideApproval = async (approved: boolean) => {
    try {
      const st = await apiFetch<WorkerState>("/api/admin/delivery-worker/approval-decision", {
        method: "POST",
        body: JSON.stringify({ decision: approved ? "APPROVED" : "DENIED", note: resumeNote.trim() || undefined })
      });
      setWorker(st);
      setResumeNote("");
      setMsg({
        type: "ok",
        text: approved
          ? "Đã ĐỒNG Ý cấp quyền. Agent đang tiếp tục chạy."
          : "Đã TỪ CHỐI quyền. Agent sẽ tự tìm hướng giải quyết khác."
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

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

      <div className="card">
        <div className="between">
          <div>
            <h3>Nhượng quyền sử dụng máy tính (Tuần tự 1 việc/lần — Không song song)</h3>
            <div className="muted" style={{ marginTop: 4 }}>
              Khi bấm nhượng quyền, Agent tự rà soát các dự án đã xác nhận còn đầu việc dở và làm lần lượt từng việc một (hoặc ưu tiên việc bạn chọn). Mọi thao tác thư mục &amp; app đều xin phép bạn qua Telegram trước.
            </div>
          </div>
          <div className="row">
            <span className={`badge ${worker?.allowed ? "badge-ok" : "badge-info"}`}>
              {worker?.allowed ? `Đang nhượng quyền (${worker.status})` : "Đang tắt"}
            </span>
            {!worker?.allowed ? (
              <button className="btn btn-sm btn-primary" onClick={() => void delegateComputer(true)}>
                Nhượng quyền sử dụng máy tính
              </button>
            ) : (
              <>
                <button className="btn btn-sm" onClick={() => void delegateComputer(true)}>
                  Rà soát lại việc còn dở
                </button>
                <button className="btn btn-sm" onClick={() => void toggleWorkerPermission(false)}>
                  Thu hồi nhượng quyền
                </button>
              </>
            )}
          </div>
        </div>

        {(worker?.activeJobId || (worker?.jobQueue && worker.jobQueue.length > 0)) && (
          <div className="muted" style={{ marginTop: 8 }}>
            Đang thực hiện: <b>{worker.activeJobId ? `Dự án #${worker.activeJobId}` : "Không có"}</b>
            {worker.jobQueue && worker.jobQueue.length > 0 && (
              <> | Hàng đợi tuần tự kế tiếp: <code>{worker.jobQueue.map((id) => `#${id}`).join(" -> ")}</code></>
            )}
          </div>
        )}

        {worker?.lastLog && (
          <div className="muted" style={{ marginTop: 8 }}>
            Trạng thái gần nhất: <code>{worker.lastLog}</code>
          </div>
        )}

        {worker?.status === "WAITING_APPROVAL" && (
          <div style={{ marginTop: 12, paddingTop: 10, borderTop: "1px solid var(--border)" }}>
            <div style={{ marginBottom: 6 }}>
              <b>Agent xin quyền {worker.approvalType === "FOLDER_ACCESS" ? "truy cập thư mục" : "chạy app / lệnh"}:</b>{" "}
              <code>{worker.approvalTarget}</code>
            </div>
            {worker.approvalReason && <div className="muted" style={{ marginBottom: 8 }}>Lý do: {worker.approvalReason}</div>}
            <div className="row">
              <input
                style={{ flex: 1 }}
                placeholder="Ghi chú (nếu từ chối hoặc gợi ý hướng khác)..."
                value={resumeNote}
                onChange={(e) => setResumeNote(e.target.value)}
              />
              <button className="btn btn-sm btn-primary" onClick={() => void decideApproval(true)}>
                Đồng ý cho phép
              </button>
              <button className="btn btn-sm" onClick={() => void decideApproval(false)}>
                Từ chối (tự tìm cách khác)
              </button>
            </div>
          </div>
        )}

        {(worker?.status === "PAUSED_FOR_HUMAN" || worker?.status === "WAITING_QA") && (
          <div style={{ marginTop: 12, paddingTop: 10, borderTop: "1px solid var(--border)" }}>
            <div style={{ marginBottom: 8 }}>
              <b>{worker.status === "WAITING_QA" ? "Đang chờ bạn nghiệm thu:" : "Đang chờ bạn xác thực:"}</b>{" "}
              {worker.pausedReason}
            </div>
            <div className="row">
              <input
                style={{ flex: 1 }}
                placeholder="Ghi chú sửa lại (bỏ trống nếu đã xử lý xong / đạt nghiệm thu)..."
                value={resumeNote}
                onChange={(e) => setResumeNote(e.target.value)}
              />
              <button className="btn btn-sm btn-primary" onClick={() => void resumeWorker()}>
                Tiếp tục chạy (Resume)
              </button>
            </div>
          </div>
        )}
      </div>

      {items.map(({ workspace: ws, milestones }) => {
        const done = milestones.filter((m) => m.status === "DONE").length;
        const pct = milestones.length === 0 ? 0 : Math.round((done * 1000) / milestones.length) / 10;
        return (
          <div className="card" key={ws.id}>
            <div className="between">
              <h3>Dự án #{ws.job.id}: {ws.job.title}</h3>
              <div className="row">
                <span className="badge badge-info">{ws.workspaceStatus === "COMPLETED" ? "Hoàn thành" : ws.workspaceStatus === "IN_REVIEW" ? "Đang nghiệm thu" : "Đang làm"}</span>
                <button
                  className="btn btn-sm btn-primary"
                  onClick={() => void (worker?.allowed ? runJobWithWorker(ws.job.id) : delegateComputer(false, ws.job.id))}
                >
                  {worker?.activeJobId === ws.job.id
                    ? "Đang thực hiện..."
                    : worker?.activeJobId
                      ? "Xếp làm kế tiếp"
                      : "Chọn làm việc này"}
                </button>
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
