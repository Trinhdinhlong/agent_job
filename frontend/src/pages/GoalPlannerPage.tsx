import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface SearchGoal {
  id: number;
  goalText: string;
  status: string;
  ttlDays: number;
  expiresAt: string;
  generatedQueriesJson: string;
  targetPlatforms: string;
  plannedMaxPages: number;
  adaptationsToday: number;
  maxAdaptationsPerDay: number;
  lastAdaptationReason?: string;
}

export function GoalPlannerPage() {
  const [goals, setGoals] = useState<SearchGoal[]>([]);
  const [goalText, setGoalText] = useState("");
  const [ttlDays, setTtlDays] = useState("7");
  const [maxAdapt, setMaxAdapt] = useState("3");
  const [msg, setMsg] = useState<{ type: "ok" | "err"; text: string } | null>(null);

  const load = async () => {
    try {
      setGoals(await apiFetch<SearchGoal[]>("/api/admin/goals"));
    } catch (e: unknown) {
      setMsg({ type: "err", text: e instanceof Error ? e.message : String(e) });
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const createGoal = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      await apiFetch("/api/admin/goals", {
        method: "POST",
        body: JSON.stringify({
          goalText,
          ttlDays: Number(ttlDays) || 7,
          maxAdaptationsPerDay: Number(maxAdapt) || 3
        })
      });
      setGoalText("");
      setMsg({ type: "ok", text: "Đã tạo mục tiêu tìm việc mới." });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const adaptGoal = async (id: number, zeroJobStreak: number, noiseRatePct: number, proposeConfigDraft: boolean) => {
    try {
      const res = await apiFetch<{ reason: string; createdDraftVersionId?: number }>(`/api/admin/goals/${id}/adapt`, {
        method: "POST",
        body: JSON.stringify({ zeroJobStreak, noiseRatePct, lastFoundJobs: zeroJobStreak > 0 ? 0 : 10, proposeConfigDraft })
      });
      setMsg({
        type: "ok",
        text: `${res.reason}${res.createdDraftVersionId ? ` (Đã tạo bản nháp cấu hình #${res.createdDraftVersionId})` : ""}`
      });
      await load();
    } catch (err: unknown) {
      setMsg({ type: "err", text: err instanceof Error ? err.message : String(err) });
    }
  };

  const setStatus = async (id: number, status: string) => {
    await apiFetch(`/api/admin/goals/${id}/status`, { method: "PATCH", body: JSON.stringify({ status }) });
    await load();
  };

  return (
    <div>
      <h1>Mục tiêu tìm việc (/goal)</h1>
      {msg && <div className={`alert ${msg.type === "ok" ? "alert-ok" : "alert-err"}`}>{msg.text}</div>}

      <form className="card" onSubmit={createGoal}>
        <h3>Tạo mục tiêu mới</h3>
        <div className="row">
          <input
            style={{ flex: 1, minWidth: 260 }}
            value={goalText}
            onChange={(e) => setGoalText(e.target.value)}
            placeholder="VD: Tìm việc Java Spring Boot backend trên Freelancer từ 200 USD trở lên"
            required
          />
          <input type="number" style={{ width: 95 }} value={ttlDays} onChange={(e) => setTtlDays(e.target.value)} title="Số ngày hiệu lực" />
          <input type="number" style={{ width: 95 }} value={maxAdapt} onChange={(e) => setMaxAdapt(e.target.value)} title="Số lần tự điều chỉnh tối đa/ngày" />
          <button type="submit" className="btn btn-primary">Tạo mục tiêu</button>
        </div>
      </form>

      <div className="card">
        <table className="table">
          <thead>
            <tr><th>Mã</th><th>Mục tiêu</th><th>Trạng thái</th><th>Sàn / Số trang</th><th>Từ khóa sinh ra</th><th>Điều chỉnh/ngày</th><th>Thao tác</th></tr>
          </thead>
          <tbody>
            {goals.map((g) => (
              <tr key={g.id}>
                <td className="muted">#{g.id}</td>
                <td>
                  <div style={{ fontWeight: 500 }}>{g.goalText}</div>
                  <div className="muted">{g.lastAdaptationReason}</div>
                </td>
                <td><span className={`badge ${g.status === "ACTIVE" ? "badge-ok" : "badge-warn"}`}>{g.status === "ACTIVE" ? "Đang chạy" : g.status === "PAUSED" ? "Tạm dừng" : "Hết hạn"}</span></td>
                <td>{g.targetPlatforms} ({g.plannedMaxPages} trang)</td>
                <td><code>{g.generatedQueriesJson}</code></td>
                <td>{g.adaptationsToday}/{g.maxAdaptationsPerDay}</td>
                <td>
                  <div className="row">
                    <button className="btn btn-sm" onClick={() => void adaptGoal(g.id, 2, 0, false)}>Mở rộng (0 việc)</button>
                    <button className="btn btn-sm" onClick={() => void adaptGoal(g.id, 0, 55, true)}>Siết lọc + Nháp</button>
                    <button className="btn btn-sm" onClick={() => void setStatus(g.id, g.status === "ACTIVE" ? "PAUSED" : "ACTIVE")}>
                      {g.status === "ACTIVE" ? "Tạm dừng" : "Tiếp tục"}
                    </button>
                  </div>
                </td>
              </tr>
            ))}
            {goals.length === 0 && <tr><td colSpan={7} className="muted">Chưa có mục tiêu nào.</td></tr>}
          </tbody>
        </table>
      </div>
    </div>
  );
}
