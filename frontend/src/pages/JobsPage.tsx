import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface Job {
  id: number;
  source: string;
  externalId: string;
  title: string;
  url: string;
  description: string;
  budgetRaw?: string;
  budgetNormalizedVnd?: number;
  totalScore?: number;
  status: string;
  guardrailPassed: boolean;
  proposalDraft?: string;
  userFeedback?: string;
  reviewTag?: string;
}

interface PageResp<T> {
  content: T[];
  totalElements: number;
}

const STATUS_VI: Record<string, string> = {
  NEW: "Mới",
  FILTERED_OUT: "Đã lọc bỏ",
  SCORED: "Đã chấm điểm",
  NOTIFIED: "Đã thông báo",
  APPLIED: "Đã gửi chào giá",
  CHATTING: "Đang trao đổi",
  IN_PROGRESS: "Đang thực hiện",
  DELIVERED: "Đã bàn giao",
  REJECTED: "Bỏ qua",
  DONE: "Hoàn thành",
  CANCELLED: "Đã hủy"
};

export function JobsPage() {
  const [jobs, setJobs] = useState<Job[]>([]);
  const [source, setSource] = useState("");
  const [status, setStatus] = useState("");
  const [minScore, setMinScore] = useState("");
  const [precisionRating, setPrecisionRating] = useState("");
  const [selected, setSelected] = useState<Job | null>(null);
  const [editedDraft, setEditedDraft] = useState("");
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      const qs = new URLSearchParams({ size: "30" });
      if (source) qs.set("source", source);
      if (status) qs.set("status", status);
      if (minScore) qs.set("minScore", minScore);
      if (precisionRating) qs.set("precisionRating", precisionRating);
      const data = await apiFetch<PageResp<Job>>(`/api/admin/jobs?${qs.toString()}`);
      setJobs(data.content);
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const updateStatus = async (id: number, newStatus: string, feedback?: string) => {
    try {
      await apiFetch(`/api/admin/jobs/${id}/status`, {
        method: "PATCH",
        body: JSON.stringify({ status: newStatus, feedback: feedback ?? null })
      });
      setMsg({ type: "ok", text: `Đã cập nhật công việc #${id} -> ${STATUS_VI[newStatus] || newStatus}` });
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const ratePrecision = async (id: number, rating: string) => {
    try {
      await apiFetch(`/api/admin/jobs/${id}/precision-rating`, {
        method: "POST",
        body: JSON.stringify({ rating })
      });
      setMsg({ type: "ok", text: `Đã gắn nhãn chất lượng cho công việc #${id}` });
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const saveEditedDraft = async () => {
    if (!selected || !editedDraft.trim()) return;
    try {
      const res = await apiFetch<{ guardrailPassed: boolean; guardrailViolations: string[] }>(
        `/api/admin/jobs/${selected.id}/draft-diff`,
        { method: "POST", body: JSON.stringify({ editedDraft }) }
      );
      setMsg({
        type: res.guardrailPassed ? "ok" : "err",
        text: res.guardrailPassed
          ? `Đã lưu bản chào giá đã sửa cho công việc #${selected.id}`
          : `Cảnh báo bộ lọc liên hệ: ${res.guardrailViolations.join(", ")}`
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const startDelivery = async (id: number) => {
    try {
      await apiFetch(`/api/admin/jobs/${id}/start-delivery`, { method: "POST" });
      setMsg({ type: "ok", text: `Đã tạo không gian bàn giao cho công việc #${id}` });
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  return (
    <div>
      <h1>Duyệt công việc</h1>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      <div className="card row">
        <select value={source} onChange={(e) => setSource(e.target.value)}>
          <option value="">Tất cả sàn</option>
          <option value="VLANCE">vLance</option>
          <option value="FREELANCER">Freelancer.com</option>
        </select>
        <select value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Tất cả trạng thái</option>
          <option value="NOTIFIED">Đã thông báo</option>
          <option value="SCORED">Đã chấm điểm</option>
          <option value="APPLIED">Đã gửi chào giá</option>
          <option value="IN_PROGRESS">Đang thực hiện</option>
          <option value="DELIVERED">Đã bàn giao</option>
          <option value="REJECTED">Bỏ qua</option>
          <option value="FILTERED_OUT">Đã lọc bỏ</option>
        </select>
        <input type="number" placeholder="Điểm tối thiểu" value={minScore} onChange={(e) => setMinScore(e.target.value)} style={{ width: 135 }} />
        <select value={precisionRating} onChange={(e) => setPrecisionRating(e.target.value)}>
          <option value="">Đánh giá: Tất cả</option>
          <option value="WORTH_BID">Đáng chào giá</option>
          <option value="NOISE">Không phù hợp (Nhiễu)</option>
          <option value="TOO_LATE">Quá muộn</option>
        </select>
        <button className="btn btn-primary" onClick={() => void load()}>Lọc</button>
      </div>

      <div className="card">
        <table className="table">
          <thead>
            <tr>
              <th>Mã</th>
              <th>Sàn</th>
              <th>Tiêu đề &amp; Ngân sách</th>
              <th>Điểm</th>
              <th>An toàn</th>
              <th>Trạng thái</th>
              <th>Thao tác duyệt tay</th>
            </tr>
          </thead>
          <tbody>
            {jobs.map((j) => (
              <tr key={j.id}>
                <td className="muted">#{j.id}</td>
                <td><span className="badge badge-info">{j.source === "VLANCE" ? "vLance" : "Freelancer"}</span></td>
                <td>
                  <div style={{ fontWeight: 500 }}>{j.title}</div>
                  <div className="muted">
                    {j.budgetRaw || "Thỏa thuận"} {j.budgetNormalizedVnd ? `(${j.budgetNormalizedVnd.toLocaleString("vi-VN")} đ)` : ""}
                  </div>
                  <a href={j.url} target="_blank" rel="noreferrer" className="link">
                    Mở trên sàn
                  </a>
                </td>
                <td>{j.totalScore ?? "-"}/100</td>
                <td>
                  <span className={`badge ${j.guardrailPassed ? "badge-ok" : "badge-err"}`}>
                    {j.guardrailPassed ? "Đạt" : "Cảnh báo"}
                  </span>
                </td>
                <td>
                  <div>{STATUS_VI[j.status] || j.status}</div>
                  <div className="muted">{j.reviewTag || "-"} {j.userFeedback ? `(${j.userFeedback})` : ""}</div>
                </td>
                <td>
                  <div className="row">
                    <button className="btn btn-sm" onClick={() => { setSelected(j); setEditedDraft(j.proposalDraft || ""); }}>
                      Xem nháp
                    </button>
                    <button className="btn btn-sm btn-primary" onClick={() => void updateStatus(j.id, "APPLIED")}>
                      Đã gửi tay
                    </button>
                    <button className="btn btn-sm" onClick={() => void updateStatus(j.id, "REJECTED", "PRICE_LOW")}>
                      Giá thấp
                    </button>
                    <button className="btn btn-sm" onClick={() => void updateStatus(j.id, "REJECTED", "WRONG_TECH")}>
                      Sai công nghệ
                    </button>
                  </div>
                </td>
              </tr>
            ))}
            {jobs.length === 0 && (
              <tr><td colSpan={7} className="muted">Chưa có công việc nào khớp bộ lọc.</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {selected && (
        <div className="card">
          <div className="between">
            <h3>Chi tiết công việc #{selected.id}: {selected.title}</h3>
            <button className="btn btn-sm" onClick={() => setSelected(null)}>Đóng</button>
          </div>
          <p className="muted">{selected.description}</p>
          <div className="row" style={{ marginBottom: 10 }}>
            <button className="btn btn-sm" onClick={() => void navigator.clipboard.writeText(selected.proposalDraft || "")}>
              Sao chép bản nháp
            </button>
            <button className="btn btn-sm btn-primary" onClick={() => void startDelivery(selected.id)}>
              Bắt đầu bàn giao dự án
            </button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "WORTH_BID")}>Đáng chào giá</button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "NOISE")}>Nhiễu</button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "TOO_LATE")}>Quá muộn</button>
          </div>
          <textarea rows={6} value={editedDraft} onChange={(e) => setEditedDraft(e.target.value)} placeholder="Chỉnh sửa bản chào giá thực tế đã gửi để Trợ lý học văn phong..." />
          <div style={{ marginTop: 8 }}>
            <button className="btn btn-primary btn-sm" onClick={() => void saveEditedDraft()}>Lưu bản chào giá đã sửa</button>
          </div>
        </div>
      )}
    </div>
  );
}
