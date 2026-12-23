import fs from "node:fs";
import path from "node:path";
import { exec } from "node:child_process";
import { promisify } from "node:util";
import { resolveSafeWorkspacePath, validateSafeCommand } from "./sandbox.mjs";

const execAsync = promisify(exec);

const BACKEND_URL = (process.env.BACKEND_URL || "http://localhost:8080").replace(/\/+$/, "");
const ADMIN_USERNAME = process.env.ADMIN_USERNAME || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "";
const LLM_API_KEY = process.env.LLM_API_KEY || "";
const LLM_MODEL = process.env.LLM_MODEL || "gemini-3-flash-preview";
const WORKSPACES_ROOT = path.resolve(process.env.WORKSPACES_ROOT || path.resolve(process.cwd(), "workspaces"));
const POLL_MS = Number(process.env.WORKER_POLL_MS || 5000);
const MAX_STEPS_PER_MILESTONE = Number(process.env.WORKER_MAX_STEPS || 6);

if (!ADMIN_PASSWORD) {
  console.error("[worker] Missing ADMIN_PASSWORD in environment.");
  process.exit(1);
}
if (!LLM_API_KEY) {
  console.error("[worker] Missing LLM_API_KEY in environment.");
  process.exit(1);
}

const AUTH_HEADER = "Basic " + Buffer.from(`${ADMIN_USERNAME}:${ADMIN_PASSWORD}`, "utf8").toString("base64");

async function api(method, apiPath, body) {
  const res = await fetch(`${BACKEND_URL}${apiPath}`, {
    method,
    headers: {
      "Authorization": AUTH_HEADER,
      "Content-Type": "application/json"
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const text = await res.text();
  if (!res.ok) {
    throw new Error(`HTTP ${res.status} ${apiPath}: ${text.slice(0, 300)}`);
  }
  return text ? JSON.parse(text) : null;
}

async function heartbeat(status, logLine, clearResumeNote = false) {
  console.log(`[worker][${status}] ${logLine}`);
  try {
    await api("POST", "/api/admin/delivery-worker/heartbeat", {
      status,
      log: logLine,
      clearResumeNote
    });
  } catch (err) {
    console.warn(`[worker] heartbeat failed: ${err.message}`);
  }
}

async function pauseAndWaitForHuman(jobId, milestoneId, reason, kind = "HUMAN") {
  console.log(`[worker] PAUSING (${kind}) for job #${jobId}: ${reason}`);
  await api("POST", "/api/admin/delivery-worker/pause", {
    jobId,
    milestoneId,
    reason,
    kind
  });

  while (true) {
    await new Promise((r) => setTimeout(r, POLL_MS));
    const st = await api("GET", "/api/admin/delivery-worker/state");
    if (!st.allowed) {
      throw new Error("Người dùng đã tắt quyền Agent tự làm việc.");
    }
    if (st.status === "RUNNING") {
      const note = st.resumeNote || "";
      await heartbeat("RUNNING", `Tiếp tục sau xác nhận của bạn${note ? `: ${note}` : ""}`, true);
      return note;
    }
  }
}

async function requestExplicitApproval(jobId, milestoneId, type, target, reason, approvedCache) {
  const cacheKey = `${type}:${target}`;
  if (approvedCache.has(cacheKey)) {
    return { approved: true, note: "" };
  }
  console.log(`[worker] REQUESTING APPROVAL (${type}): ${target}`);
  await api("POST", "/api/admin/delivery-worker/request-approval", {
    jobId,
    milestoneId,
    type,
    target,
    reason
  });

  while (true) {
    await new Promise((r) => setTimeout(r, POLL_MS));
    const st = await api("GET", "/api/admin/delivery-worker/state");
    if (!st.allowed) {
      throw new Error("Người dùng đã tắt quyền Agent tự làm việc.");
    }
    if (st.approvalDecision === "APPROVED") {
      approvedCache.add(cacheKey);
      await heartbeat("RUNNING", `Đã được bạn đồng ý quyền (${type}): ${target}`);
      return { approved: true, note: st.approvalNote || "" };
    }
    if (st.approvalDecision === "DENIED") {
      await heartbeat("RUNNING", `Bạn từ chối (${type}): ${target} — Agent tự tìm hướng giải quyết khác...`);
      return { approved: false, note: st.approvalNote || "Người dùng từ chối cấp quyền." };
    }
  }
}

function listWorkspaceFiles(dir, baseDir = dir, depth = 0) {
  if (depth > 4 || !fs.existsSync(dir)) return [];
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  const out = [];
  for (const e of entries) {
    if (e.name === "node_modules" || e.name === ".git" || e.name === "target" || e.name === "__pycache__") continue;
    const full = path.join(dir, e.name);
    const rel = path.relative(baseDir, full).replace(/\\/g, "/");
    if (e.isDirectory()) {
      out.push(...listWorkspaceFiles(full, baseDir, depth + 1));
    } else {
      out.push(rel);
    }
  }
  return out.slice(0, 60);
}

function resolveHostWorkspaceDir(localPathFromDb) {
  // Backend stores `/app/workspaces/<folder>` inside Docker; map folder name onto host `WORKSPACES_ROOT/<folder>`
  const folder = path.basename((localPathFromDb || "").replace(/\\/g, "/"));
  if (!folder || !/^[a-zA-Z0-9_-]+$/.test(folder)) {
    throw new Error(`Invalid workspace folder name: ${localPathFromDb}`);
  }
  const hostDir = resolveSafeWorkspacePath(WORKSPACES_ROOT, folder);
  fs.mkdirSync(hostDir, { recursive: true });
  return hostDir;
}

async function callGeminiAction(systemPrompt, userPrompt) {
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${LLM_MODEL}:generateContent?key=${LLM_API_KEY}`;
  const body = {
    systemInstruction: { parts: [{ text: systemPrompt }] },
    contents: [{ role: "user", parts: [{ text: userPrompt }] }],
    generationConfig: {
      temperature: 0.2,
      responseMimeType: "application/json"
    }
  };
  const res = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  const raw = await res.text();
  if (!res.ok) {
    throw new Error(`Gemini HTTP ${res.status}: ${raw.slice(0, 300)}`);
  }
  const json = JSON.parse(raw);
  const text = json?.candidates?.[0]?.content?.parts?.[0]?.text;
  if (!text) {
    throw new Error("Empty Gemini response");
  }
  const cleaned = text.replace(/^```json\s*/i, "").replace(/```$/i, "").trim();
  return JSON.parse(cleaned);
}

async function executeMilestone(jobId, wsDir, specText, milestone, initialUserNote = "") {
  const systemPrompt = `
Bạn là Local Delivery Execution Agent làm việc trong thư mục dự án cô lập (sandbox) để hoàn thành từng mốc công việc (milestone) theo SPEC.md.
BẮT BUỘC trả về JSON đúng schema:
{
  "action": "WRITE_FILES" | "RUN_COMMAND" | "NEED_HUMAN" | "MILESTONE_READY_FOR_QA",
  "summary": "Tóm tắt ngắn tiếng Việt những gì bạn vừa làm",
  "files": [ { "path": "đường/dẫn/tương/đối", "content": "nội dung file đầy đủ" } ],
  "command": "lệnh build/test an toàn chạy trong thư mục dự án (chỉ dùng mvn/java/node/npm/python/pytest/git/docker)",
  "humanPrompt": "nếu action=NEED_HUMAN, ghi rõ bước cần con người xác thực/cung cấp"
}
Quy tắc cứng:
- Không bao giờ truy cập đường dẫn ngoài thư mục dự án (không dùng .. hay đường dẫn tuyệt đối).
- Không tự vượt CAPTCHA/login; nếu cần tài khoản, API key, xác minh con người hoặc thiếu dữ liệu từ khách -> trả action="NEED_HUMAN".
- Luôn viết mã nguồn sạch, có test hoặc script chạy kiểm chứng trước khi báo MILESTONE_READY_FOR_QA.
`.trim();

  let history = initialUserNote ? `Ghi chú/yêu cầu sửa từ người dùng: ${initialUserNote}\n` : "";
  const approvedCache = new Set();

  // Always ask explicit user permission via Telegram before touching this project folder
  const folderGate = await requestExplicitApproval(
    jobId,
    milestone.id,
    "FOLDER_ACCESS",
    wsDir,
    `Cần quyền đọc/ghi mã nguồn trong thư mục dự án để thực hiện mốc "${milestone.title}".`,
    approvedCache
  );
  if (!folderGate.approved) {
    await heartbeat("IDLE", `Bạn không cấp quyền truy cập thư mục ${wsDir}. Agent dừng thao tác file.`);
    return;
  }

  for (let step = 1; step <= MAX_STEPS_PER_MILESTONE; step++) {
    const st = await api("GET", "/api/admin/delivery-worker/state");
    if (!st.allowed) {
      throw new Error("Quyền Agent đã bị tắt trong lúc chạy.");
    }

    const existingFiles = listWorkspaceFiles(wsDir);
    const prompt = `
MỐC CÔNG VIỆC #${milestone.id}: ${milestone.title}
Tiêu chí nghiệm thu: ${milestone.acceptanceCriteria || "Đạt kiểm thử và chạy đúng yêu cầu"}

SPEC.md:
${specText.slice(0, 5000)}

Danh sách file hiện có trong thư mục dự án:
${existingFiles.join("\n") || "(trống)"}

Lịch sử các bước trước:
${history || "(bước đầu tiên)"}

Hãy quyết định bước tiếp theo (${step}/${MAX_STEPS_PER_MILESTONE}).
`.trim();

    await heartbeat("RUNNING", `Dự án #${jobId} | Mốc #${milestone.id} — Bước ${step}/${MAX_STEPS_PER_MILESTONE}: Đang phân tích...`);
    const plan = await callGeminiAction(systemPrompt, prompt);

    if (plan.action === "WRITE_FILES" && Array.isArray(plan.files)) {
      const written = [];
      for (const f of plan.files) {
        const target = resolveSafeWorkspacePath(wsDir, f.path);
        fs.mkdirSync(path.dirname(target), { recursive: true });
        fs.writeFileSync(target, String(f.content ?? ""), "utf8");
        written.push(f.path);
      }
      const line = `Đã ghi ${written.length} file: ${written.join(", ")}. ${plan.summary || ""}`;
      history += `\n[Step ${step}] WRITE_FILES: ${line}`;
      await heartbeat("RUNNING", line);
      continue;
    }

    if (plan.action === "RUN_COMMAND" && plan.command) {
      const safeCmd = validateSafeCommand(plan.command);
      const cmdGate = await requestExplicitApproval(
        jobId,
        milestone.id,
        "APP_COMMAND",
        safeCmd,
        plan.summary || `Chạy lệnh kiểm thử/build cho mốc "${milestone.title}".`,
        approvedCache
      );
      if (!cmdGate.approved) {
        history += `\n[Step ${step}] APPROVAL_DENIED for command "${safeCmd}" (${cmdGate.note}). TUYỆT ĐỐI KHÔNG dùng app/lệnh này nữa — hãy tự tìm hướng giải quyết khác không cần chạy lệnh bị từ chối.`;
        continue;
      }
      await heartbeat("RUNNING", `Chạy kiểm thử trong sandbox: ${safeCmd}`);
      try {
        const { stdout, stderr } = await execAsync(safeCmd, {
          cwd: wsDir,
          timeout: 90_000,
          maxBuffer: 1024 * 1024
        });
        const out = `${stdout}\n${stderr}`.trim().slice(-1800);
        history += `\n[Step ${step}] RUN_COMMAND (${safeCmd}) PASS:\n${out}`;
      } catch (err) {
        const out = `${err.stdout || ""}\n${err.stderr || err.message}`.trim().slice(-1800);
        history += `\n[Step ${step}] RUN_COMMAND (${safeCmd}) FAIL:\n${out}`;
      }
      continue;
    }

    if (plan.action === "NEED_HUMAN") {
      const note = await pauseAndWaitForHuman(
        jobId,
        milestone.id,
        plan.humanPrompt || plan.summary || "Cần bạn xác thực hoặc bổ sung thông tin.",
        "HUMAN"
      );
      history += `\n[Step ${step}] HUMAN_RESOLVED: ${note || "Người dùng đã xác nhận hoàn tất."}`;
      continue;
    }

    if (plan.action === "MILESTONE_READY_FOR_QA") {
      await api("PATCH", `/api/admin/delivery/milestones/${milestone.id}`, { status: "REVIEW" });
      const qaNote = await pauseAndWaitForHuman(
        jobId,
        milestone.id,
        `Mốc "${milestone.title}" đã hoàn tất tại ${wsDir}.\nTóm tắt: ${plan.summary || "Đã hoàn thành và kiểm thử."}\nHãy kiểm tra nghiệm thu: nếu OK bấm Đánh dấu xong rồi /resume_worker, nếu cần sửa nhắn /resume_worker <điểm cần sửa>.`,
        "QA"
      );
      if (qaNote && qaNote.trim().length > 0) {
        // User requested a fix -> loop again with their QA feedback!
        history += `\n[QA FIX REQUEST]: ${qaNote}`;
        continue;
      }
      return;
    }
  }

  // Max steps reached without QA completion -> ask human to inspect
  await pauseAndWaitForHuman(
    jobId,
    milestone.id,
    `Mốc "${milestone.title}" đã chạy hết ${MAX_STEPS_PER_MILESTONE} bước tự động. Hãy kiểm tra thư mục ${wsDir} và nhắn /resume_worker <hướng dẫn> để chạy tiếp.`,
    "HUMAN"
  );
}

async function runJob(jobId) {
  const all = await api("GET", "/api/admin/delivery/workspaces");
  const entry = all.find((x) => Number(x.workspace?.job?.id) === Number(jobId));
  if (!entry) {
    await heartbeat("IDLE", `Không tìm thấy workspace cho dự án #${jobId}. Hãy chạy /start_job ${jobId} trước.`);
    return;
  }

  const wsDir = resolveHostWorkspaceDir(entry.workspace.localPath);
  const specPath = resolveSafeWorkspacePath(wsDir, "SPEC.md");
  const specText = fs.existsSync(specPath) ? fs.readFileSync(specPath, "utf8") : (entry.workspace.job.title || "");

  const pendingMilestones = (entry.milestones || []).filter((m) => m.status !== "DONE");
  if (pendingMilestones.length === 0) {
    await heartbeat("COMPLETED", `Dự án #${jobId} đã hoàn tất toàn bộ mốc công việc!`);
    return;
  }

  for (const ms of pendingMilestones) {
    await executeMilestone(jobId, wsDir, specText, ms);
  }

  await heartbeat("COMPLETED", `Dự án #${jobId} đã hoàn tất mọi mốc và chờ bạn bàn giao cho khách!`);
  await api("POST", "/api/admin/delivery-worker/next");
}

async function main() {
  console.log(`[worker] Local Delivery Worker started (Strict Sequential Mode — NEVER parallel).`);
  console.log(`[worker] Backend: ${BACKEND_URL}`);
  console.log(`[worker] Sandbox Root: ${WORKSPACES_ROOT}`);
  console.log(`[worker] Waiting for computer delegation + queued job from Web UI / Telegram...`);

  let runningLock = false;

  while (true) {
    if (!runningLock) {
      try {
        const st = await api("GET", "/api/admin/delivery-worker/state");
        if (st.allowed && st.activeJobId && st.status === "QUEUED") {
          runningLock = true;
          try {
            await heartbeat("RUNNING", `Bắt đầu thực thi tuần tự dự án #${st.activeJobId} trong sandbox...`);
            await runJob(st.activeJobId);
          } finally {
            runningLock = false;
          }
        }
      } catch (err) {
        runningLock = false;
        console.error(`[worker] Loop error: ${err.message}`);
        await heartbeat("PAUSED_FOR_HUMAN", `Lỗi khi chạy: ${err.message}`);
      }
    }
    await new Promise((r) => setTimeout(r, POLL_MS));
  }
}

main();
