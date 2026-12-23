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
      setMsg({ type: "ok", text: `Job #${id} -> ${newStatus}` });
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
      setMsg({ type: "ok", text: `Job #${id} rated ${rating}` });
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
          ? `Đã lưu EDITED_PROPOSAL cho job #${selected.id}`
          : `Cảnh báo ContactGuardRegex: ${res.guardrailViolations.join(", ")}`
      });
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  const startDelivery = async (id: number) => {
    try {
      await apiFetch(`/api/admin/jobs/${id}/start-delivery`, { method: "POST" });
      setMsg({ type: "ok", text: `Đã khởi tạo Delivery Workspace cho Job #${id}` });
      await load();
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  return (
    <div>
      <h1>Jobs Triage</h1>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      <div className="card row">
        <select value={source} onChange={(e) => setSource(e.target.value)}>
          <option value="">Tất cả nguồn</option>
          <option value="VLANCE">VLANCE</option>
          <option value="FREELANCER">FREELANCER</option>
        </select>
        <select value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Tất cả trạng thái</option>
          <option value="NOTIFIED">NOTIFIED</option>
          <option value="SCORED">SCORED</option>
          <option value="APPLIED">APPLIED</option>
          <option value="IN_PROGRESS">IN_PROGRESS</option>
          <option value="DELIVERED">DELIVERED</option>
          <option value="REJECTED">REJECTED</option>
          <option value="FILTERED_OUT">FILTERED_OUT</option>
        </select>
        <input type="number" placeholder="Điểm tối thiểu" value={minScore} onChange={(e) => setMinScore(e.target.value)} style={{ width: 130 }} />
        <select value={precisionRating} onChange={(e) => setPrecisionRating(e.target.value)}>
          <option value="">Rating: Tất cả</option>
          <option value="WORTH_BID">WORTH_BID</option>
          <option value="NOISE">NOISE</option>
          <option value="TOO_LATE">TOO_LATE</option>
        </select>
        <button className="btn btn-primary" onClick={() => void load()}>Lọc</button>
      </div>

      <div className="card">
        <table className="table">
          <thead>
            <tr>
              <th>ID</th>
              <th>Nguồn</th>
              <th>Tiêu đề &amp; Ngân sách</th>
              <th>Điểm</th>
              <th>Guard</th>
              <th>Trạng thái</th>
              <th>Duyệt tay</th>
            </tr>
          </thead>
          <tbody>
            {jobs.map((j) => (
              <tr key={j.id}>
                <td className="muted">#{j.id}</td>
                <td><span className="badge badge-info">{j.source}</span></td>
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
                    {j.guardrailPassed ? "PASS" : "BLOCK"}
                  </span>
                </td>
                <td>
                  <div>{j.status}</div>
                  <div className="muted">{j.reviewTag || "-"} {j.userFeedback ? `(${j.userFeedback})` : ""}</div>
                </td>
                <td>
                  <div className="row">
                    <button className="btn btn-sm" onClick={() => { setSelected(j); setEditedDraft(j.proposalDraft || ""); }}>
                      Draft
                    </button>
                    <button className="btn btn-sm btn-primary" onClick={() => void updateStatus(j.id, "APPLIED")}>
                      Đã gửi tay
                    </button>
                    <button className="btn btn-sm" onClick={() => void updateStatus(j.id, "REJECTED", "PRICE_LOW")}>
                      Giá thấp
                    </button>
                    <button className="btn btn-sm" onClick={() => void updateStatus(j.id, "REJECTED", "WRONG_TECH")}>
                      Sai tech
                    </button>
                  </div>
                </td>
              </tr>
            ))}
            {jobs.length === 0 && (
              <tr><td colSpan={7} className="muted">Không có job nào khớp bộ lọc.</td></tr>
            )}
          </tbody>
        </table>
      </div>

      {selected && (
        <div className="card">
          <div className="between">
            <h3>Chi tiết Job #{selected.id}: {selected.title}</h3>
            <button className="btn btn-sm" onClick={() => setSelected(null)}>Đóng</button>
          </div>
          <p className="muted">{selected.description}</p>
          <div className="row" style={{ marginBottom: 10 }}>
            <button className="btn btn-sm" onClick={() => void navigator.clipboard.writeText(selected.proposalDraft || "")}>
              Copy Draft
            </button>
            <button className="btn btn-sm btn-primary" onClick={() => void startDelivery(selected.id)}>
              Khởi tạo Delivery Workspace
            </button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "WORTH_BID")}>WORTH_BID</button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "NOISE")}>NOISE</button>
            <button className="btn btn-sm" onClick={() => void ratePrecision(selected.id, "TOO_LATE")}>TOO_LATE</button>
          </div>
          <textarea rows={6} value={editedDraft} onChange={(e) => setEditedDraft(e.target.value)} placeholder="Sửa bản chào giá gửi thật để lưu EDITED_PROPOSAL..." />
          <div style={{ marginTop: 8 }}>
            <button className="btn btn-primary btn-sm" onClick={() => void saveEditedDraft()}>Lưu Edited Draft</button>
          </div>
        </div>
      )}
    </div>
  );
}
