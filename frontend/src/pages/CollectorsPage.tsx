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
      setMsg(`Scan hoàn tất: fetched=${res.totalFetched}, deduped=${res.totalSkippedDuplicate}`);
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
    if (!next && !confirm("Tắt DRY-RUN để chạy LIVE thật?")) return;
    await apiFetch("/api/admin/collector/dry-run", {
      method: "POST",
      body: JSON.stringify({ dryRun: next })
    });
    await load();
  };

  return (
    <div>
      <div className="between" style={{ marginBottom: 16 }}>
        <h1 style={{ margin: 0 }}>Collectors &amp; KPI</h1>
        <div className="row">
          <button className="btn" onClick={() => void toggleDryRun()}>
            Mode: {kpi?.dryRun ? "DRY-RUN" : "LIVE"}
          </button>
          <button className="btn btn-primary" disabled={busy} onClick={() => void triggerScan()}>
            Scan Now
          </button>
        </div>
      </div>

      {msg && <div className="alert alert-ok">{msg}</div>}

      {kpi && (
        <div className="kpi-grid">
          <div className="kpi-box">
            <div className="kpi-label">Budget Today</div>
            <div className="kpi-val">{kpi.llmCost.budgetUsedPctToday.toFixed(1)}%</div>
            <div className="muted">Cap ${kpi.llmCost.dailyBudgetUsd}/day</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">Circuit Breaker</div>
            <div className="kpi-val">{kpi.llmCost.circuitBreakerTripped ? "TRIPPED" : "OK"}</div>
            <div className="muted">{kpi.llmCost.totalCalls} calls (7d)</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">ContactGuard Blocks</div>
            <div className="kpi-val">{kpi.guardrailStats.contactGuardBlocks}</div>
            <div className="muted">Scope creep: {kpi.guardrailStats.scopeCreepCount}</div>
          </div>
          <div className="kpi-box">
            <div className="kpi-label">28d Gate Decision</div>
            <div className="kpi-val">{gate?.decision ?? "-"}</div>
            <div className="muted">{gate?.blockingReasons.length ?? 0} blockers</div>
          </div>
        </div>
      )}

      {kpi && (
        <div className="card">
          <h3>Collectors Status</h3>
          <table className="table">
            <thead>
              <tr><th>Platform</th><th>Enabled</th><th>0-Job Streak</th><th>Fetched / Deduped / Filtered / Scored / Notified</th><th>Last Run</th></tr>
            </thead>
            <tbody>
              {Object.entries(kpi.collectorStatus).map(([src, st]) => {
                const m = kpi.jobsBySource[src];
                return (
                  <tr key={src}>
                    <td style={{ fontWeight: 500 }}>{src}</td>
                    <td><span className={`badge ${st.enabled ? "badge-ok" : "badge-warn"}`}>{st.enabled ? "ENABLED" : "DISABLED"}</span></td>
                    <td>{st.zeroJobStreak}</td>
                    <td>{m ? `${m.fetched} / ${m.deduped} / ${m.filteredOut} / ${m.scored} / ${m.notified}` : "-"}</td>
                    <td className="muted">{st.lastRunAt || "-"}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {gate && (
        <div className="card">
          <h3>Week 4 Gate Review Summary (28d)</h3>
          <pre className="pre">{gate.markdownSummary}</pre>
        </div>
      )}
    </div>
  );
}
