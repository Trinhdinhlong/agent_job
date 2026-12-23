import { useEffect, useState } from "react";
import { apiFetch } from "../api/client";

interface KpiSummary {
  windowDays: number;
  dryRun: boolean;
  llmCost: {
    totalCostUsd: number;
    totalCalls: number;
    budgetUsedPctToday: number;
    dailyBudgetUsd: number;
    circuitBreakerTripped: boolean;
  };
  guardrailStats: {
    contactGuardBlocks: number;
    guardrailFailedJobs: number;
    scopeCreepCount: number;
  };
  collectorStatus: Record<string, { enabled: boolean; lastRunAt: string | null; zeroJobStreak: number }>;
  jobsBySource: Record<string, { fetched: number; deduped: number; filteredOut: number; scored: number; notified: number }>;
}

interface GateReview {
  decision: string;
  markdownSummary: string;
  blockingReasons: string[];
}

export function CollectorsPage() {
  const [kpi, setKpi] = useState<KpiSummary | null>(null);
  const [gate, setGate] = useState<GateReview | null>(null);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<string | null>(null);

  const load = async () => {
    try {
      const [k, g] = await Promise.all([
        apiFetch<KpiSummary>("/api/admin/kpi-summary?days=7"),
        apiFetch<GateReview>("/api/admin/gate-review?days=28")
      ]);
      setKpi(k);
      setGate(g);
    } catch (e: unknown) {
      setMsg(e instanceof Error ? e.message : String(e));
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const triggerScan = async () => {
    if (!confirm("Xác nhận chạy 1 lượt quét ngay?")) return;
    setBusy(true);
    try {
      const res = await apiFetch<{ totalFetched: number; totalSkippedDuplicate: number }>("/api/admin/scan-now", { method: "POST" });
      setMsg(`Quét xong: lấy về ${res.totalFetched} tin, bỏ qua trùng ${res.totalSkippedDuplicate} tin.`);
      await load();
    } catch (e: unknown) {
      setMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  const toggleDryRun = async () => {
    if (!kpi) return;
    const next = !kpi.dryRun;
    if (!next && !confirm("Tắt chế độ chạy thử (DRY-RUN) để chuyển sang chạy thật?")) return;
    await apiFetch("/api/admin/collector/dry-run", {
      method: "POST",
      body: JSON.stringify({ dryRun: next })
    });
    await load();
  };

  return (
    <div>
      <div className="between" style={{ marginBottom: 16 }}>
        <h1 style={{ margin: 0 }}>Bộ quét &amp; Chỉ số</h1>
        <div className="row">
          <button className="btn" onClick={() => void toggleDryRun()}>
            Chế độ: {kpi?.dryRun ? "Chạy thử (DRY-RUN)" : "Chạy thật (LIVE)"}
          </button>
          <button className="btn btn-primary" disabled={busy} onClick={() => void triggerScan()}>
            Quét ngay
          </button>
        </div>
      </div>

      {msg && <div className="alert alert-ok">{msg}</div>}

      {kpi && (
        <div className="kpi-grid">
          <div className="kpi-box">
            <div className="kpi-label">Ngân sách AI hôm nay</div>
            <div className="kpi-val">{kpi.llmCost.budgetUsedPctToday.toFixed(1)}%</div>
            <div className="muted">Giới hạn ${kpi.llmCost.dailyBudgetUsd}/ngày</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">Ngắt mạch chi phí</div>
            <div className="kpi-val">{kpi.llmCost.circuitBreakerTripped ? "ĐÃ NGẮT" : "Bình thường"}</div>
            <div className="muted">{kpi.llmCost.totalCalls} lượt gọi (7 ngày)</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">Chặn lọt liên hệ</div>
            <div className="kpi-val">{kpi.guardrailStats.contactGuardBlocks}</div>
            <div className="muted">Phát sinh ngoài phạm vi: {kpi.guardrailStats.scopeCreepCount}</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">Đánh giá 28 ngày</div>
            <div className="kpi-val">{gate?.decision === "READY_FOR_NEXT_PHASE" ? "Sẵn sàng" : "Chưa đạt"}</div>
            <div className="muted">{gate?.blockingReasons.length ?? 0} điểm cần xử lý</div>
          </div>
        </div>
      )}

      {kpi && (
        <div className="card">
          <h3>Trạng thái bộ quét từng sàn</h3>
          <table className="table">
            <thead>
              <tr><th>Nền tảng</th><th>Trạng thái</th><th>Chuỗi 0 việc</th><th>Lấy về / Trùng / Lọc bỏ / Chấm / Thông báo</th><th>Lần quét cuối</th></tr>
            </thead>
            <tbody>
              {Object.entries(kpi.collectorStatus).map(([src, st]) => {
                const m = kpi.jobsBySource[src];
                return (
                  <tr key={src}>
                    <td style={{ fontWeight: 500 }}>{src === "VLANCE" ? "vLance" : "Freelancer.com"}</td>
                    <td><span className={`badge ${st.enabled ? "badge-ok" : "badge-warn"}`}>{st.enabled ? "Đang bật" : "Đang tắt"}</span></td>
                    <td>{st.zeroJobStreak}</td>
                    <td>{m ? `${m.fetched} / ${m.deduped} / ${m.filteredOut} / ${m.scored} / ${m.notified}` : "-"}</td>
                    <td className="muted">{st.lastRunAt || "Chưa chạy"}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {gate && (
        <div className="card">
          <h3>Báo cáo tổng kết 28 ngày</h3>
          <pre className="pre">{gate.markdownSummary}</pre>
        </div>
      )}
    </div>
  );
}
