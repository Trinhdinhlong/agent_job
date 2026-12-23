import { chromium } from "playwright";
import path from "node:path";
import readline from "node:readline";
import { fileURLToPath } from "node:url";

/**
 * Scoped Local Browser Agent (Human-in-the-Loop)
 * ----------------------------------------------
 * Security & Scope Guardrails:
 * 1. HARD DOMAIN ALLOWLIST: Main-frame navigation is locked ONLY to `vlance.vn` and `vn.freelancer.com`.
 * 2. STRICTLY READ-ONLY: Never submits bids, never clicks payment/send buttons, never edits profiles.
 * 3. HUMAN-IN-THE-LOOP ON VERIFICATION: If a CAPTCHA / anti-bot screen appears, the agent STOPS immediately,
 *    notifies you on Telegram & Web Chat, and waits for YOU to complete verification manually in the visible
 *    Chrome window and press Enter to resume (NEVER attempts to solve or bypass challenges).
 * 4. ISOLATED PROFILE: Uses a dedicated `.chrome-profile` folder inside `local-browser-agent/`,
 *    never touching your personal Chrome tabs, Zalo, Gmail, or local files.
 */

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PROFILE_DIR = path.join(__dirname, ".chrome-profile");

const ALLOWED_DOCUMENT_HOSTS = new Set([
  "vlance.vn",
  "www.vlance.vn",
  "vn.freelancer.com",
  "www.vn.freelancer.com"
]);

const VLANCE_URLS = [
  "https://www.vlance.vn/viec-lam-freelance"
];

const BACKEND_URL = (process.env.COPILOT_BACKEND_URL || "http://localhost:8080").replace(/\/+$/, "");
const ADMIN_USERNAME = process.env.ADMIN_USERNAME || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "";
const ADMIN_API_KEY = process.env.ADMIN_API_KEY || "";

const args = process.argv.slice(2);
const WATCH_MODE = args.includes("--watch");
const HEADLESS = args.includes("--headless");
const INTERVAL_MIN = Number(process.env.AGENT_SCAN_INTERVAL_MIN || "25");

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

function randomDelay(minMs = 1500, maxMs = 3500) {
  return sleep(Math.floor(minMs + Math.random() * (maxMs - minMs)));
}

function buildAuthHeaders() {
  const headers = { "Content-Type": "application/json" };
  if (ADMIN_API_KEY) {
    headers["X-Admin-Key"] = ADMIN_API_KEY;
  } else {
    headers["Authorization"] = "Basic " + Buffer.from(`${ADMIN_USERNAME}:${ADMIN_PASSWORD}`).toString("base64");
  }
  return headers;
}

async function notifyHumanOnTelegram(message) {
  try {
    const resp = await fetch(`${BACKEND_URL}/api/admin/ops/notify-human`, {
      method: "POST",
      headers: buildAuthHeaders(),
      body: JSON.stringify({ message })
    });
    if (resp.ok) {
      const data = await resp.json();
      console.log(`[LocalAgent] Đã gửi thông báo cho bạn (Telegram=${data.telegramSent}, WebChat=${data.loggedToWebChat}).`);
    }
  } catch (err) {
    console.warn("[LocalAgent] Không gửi được thông báo tới Backend:", err.message);
  }
}

function waitForHumanEnter(promptText) {
  return new Promise((resolve) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    rl.question(promptText, () => {
      rl.close();
      resolve();
    });
  });
}

function parseVndMin(raw) {
  if (!raw) return null;
  const cleaned = raw.replace(/\./g, "").replace(/,/g, "");
  const m = cleaned.match(/(\d{4,10})/);
  if (m) return Number(m[1]);
  const trieu = raw.toLowerCase().match(/(\d+(?:[.,]\d+)?)\s*(?:triệu|tr)/);
  if (trieu) return Math.round(parseFloat(trieu[1].replace(",", ".")) * 1_000_000);
  return null;
}

function extractExternalId(url, title) {
  const numMatch = url.match(/(\d{4,10})/);
  if (numMatch) return `vlance:${numMatch[1]}`;
  let hash = 0;
  const src = `${url}|${title}`;
  for (let i = 0; i < src.length; i++) {
    hash = ((hash << 5) - hash + src.charCodeAt(i)) | 0;
  }
  return `vlance:${Math.abs(hash)}`;
}

async function detectChallenge(page) {
  try {
    const bodyText = await page.evaluate(() => (document.body?.innerText || "").slice(0, 2000).toLowerCase());
    const markers = [
      "verify you are human",
      "checking your browser",
      "just a moment",
      "cf-turnstile",
      "g-recaptcha",
      "hcaptcha",
      "xác minh bạn là con người"
    ];
    return markers.some((m) => bodyText.includes(m));
  } catch {
    return false;
  }
}

async function humanScroll(page) {
  for (let i = 0; i < 4; i++) {
    await page.mouse.wheel(0, 420 + Math.floor(Math.random() * 250));
    await sleep(600 + Math.floor(Math.random() * 450));
  }
}

async function scrapeVlance(page) {
  const collected = new Map();

  for (const url of VLANCE_URLS) {
    console.log(`[LocalAgent] Đang mở (chỉ đọc): ${url}`);
    try {
      const resp = await page.goto(url, { waitUntil: "domcontentloaded", timeout: 25000 });
      await randomDelay(1500, 2800);

      const needsHuman = (resp && resp.status() === 403) || (await detectChallenge(page));
      if (needsHuman) {
        const alertMsg =
          `[Cần xác minh thủ công] vLance yêu cầu xác minh người thật tại ${url}. ` +
          `Agent đã tạm dừng — hãy hoàn tất xác minh trên cửa sổ Chrome rồi quay lại terminal nhấn Enter để tiếp tục đọc việc.`;
        console.warn("[LocalAgent] " + alertMsg);
        await notifyHumanOnTelegram(alertMsg);

        if (HEADLESS || !process.stdin.isTTY) {
          console.log("[LocalAgent] Đang chạy nền không tương tác -> dừng an toàn chờ bạn chạy lại ở chế độ có cửa sổ.");
          return Array.from(collected.values());
        }

        await waitForHumanEnter("\n>>> Sau khi bạn xác minh xong trên cửa sổ Chrome và thấy danh sách việc vLance, nhấn ENTER để Agent đọc tiếp: ");
        await randomDelay(1000, 1800);

        if (await detectChallenge(page)) {
          console.warn("[LocalAgent] Trang vẫn còn màn hình xác minh -> dừng an toàn.");
          return Array.from(collected.values());
        }
      }

      await humanScroll(page);

      // Click "IT và Lập trình" category in left sidebar like a real user if visible
      try {
        const itLink = page.locator("a", { hasText: /IT và Lập trình/i }).first();
        if (await itLink.isVisible({ timeout: 2500 })) {
          console.log("[LocalAgent] Đang bấm chọn danh mục: IT và Lập trình...");
          await itLink.click();
          await randomDelay(2000, 3500);
          await humanScroll(page);
        }
      } catch {
        // Continue with current listing page if sidebar link not clicked
      }

      const rawJobs = await page.evaluate(() => {
        const results = [];
        const links = Array.from(document.querySelectorAll('a[href*="/du-an/"], a[href*="/viec-lam/"], a[href*="/viec-lam-"]'));
        const seen = new Set();

        for (const a of links) {
          const href = a.getAttribute("href") || "";
          const title = (a.textContent || "").trim().replace(/\s+/g, " ");
          if (!title || title.length < 12 || seen.has(href)) continue;
          if (/viec-lam-freelance\/?$/i.test(href) || /dang-du-an|nang-cap|huong-dan/i.test(href)) continue;
          seen.add(href);

          const fullUrl = href.startsWith("http") ? href : `https://www.vlance.vn${href.startsWith("/") ? "" : "/"}${href}`;
          const card = a.closest("div.job-item, div.fr-item, article, li, div.row, div") || a.parentElement;
          const cardText = (card?.innerText || "").replace(/\s+/g, " ").trim();

          const idMatch = cardText.match(/ID:\s*(\d{4,10})/i);
          const budgetMatch = cardText.match(/([\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr)(?:\s*-\s*[\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr))?)/i);
          const budgetRaw = budgetMatch ? budgetMatch[1].trim() : "Thỏa thuận";

          const skills = Array.from(card?.querySelectorAll("a[href*='ky-nang'], span.tag, a.tag, span.badge, a[href*='linh-vuc']") || [])
            .map((el) => (el.textContent || "").trim())
            .filter((s) => s.length > 0 && s.length <= 32)
            .slice(0, 8);

          results.push({
            externalIdHint: idMatch ? `vlance:${idMatch[1]}` : null,
            title,
            url: fullUrl,
            budgetRaw,
            description: cardText.slice(0, 700),
            skills
          });
        }
        return results;
      });

      for (const item of rawJobs) {
        const extId = item.externalIdHint || extractExternalId(item.url, item.title);
        if (!collected.has(extId)) {
          collected.set(extId, {
            source: "VLANCE",
            externalId: extId,
            title: item.title,
            url: item.url,
            description: item.description,
            currency: "VND",
            budgetRaw: item.budgetRaw,
            budgetMin: parseVndMin(item.budgetRaw),
            language: "vi",
            skills: item.skills
          });
        }
      }
      console.log(`[LocalAgent] Đã đọc ${rawJobs.length} mục tại ${url} (tổng unique: ${collected.size})`);
      if (collected.size >= 20) break;
    } catch (err) {
      console.warn(`[LocalAgent] Lỗi đọc ${url}: ${err.message}`);
    }
    await randomDelay(1800, 3200);
  }

  return Array.from(collected.values()).slice(0, 25);
}

async function pushToBackend(jobs) {
  if (!jobs.length) {
    console.log("[LocalAgent] Không có job mới để gửi về Backend.");
    return;
  }

  const resp = await fetch(`${BACKEND_URL}/api/admin/jobs/import`, {
    method: "POST",
    headers: buildAuthHeaders(),
    body: JSON.stringify(jobs)
  });

  if (!resp.ok) {
    const body = await resp.text();
    throw new Error(`Backend import thất bại (HTTP ${resp.status}): ${body}`);
  }
  const summary = await resp.json();
  console.log("[LocalAgent] Đã đẩy về Backend thành công:", JSON.stringify(summary));
}

async function checkBrowserAgentPermission() {
  const resp = await fetch(`${BACKEND_URL}/api/admin/browser-agent/permission`, {
    method: "GET",
    headers: buildAuthHeaders()
  });
  if (!resp.ok) {
    throw new Error(`Không kiểm tra được quyền tự thao tác từ Backend (HTTP ${resp.status})`);
  }
  const data = await resp.json();
  return Boolean(data.allowed);
}

function parseDeadlineHours(text) {
  if (!text) return 9999;
  const lower = text.toLowerCase();
  if (lower.includes("hết hạn") || lower.includes("đã đóng")) return -1;
  const days = lower.match(/(\d+)\s*ngày/);
  const hours = lower.match(/(\d+)\s*giờ/);
  if (!days && !hours) return 9999;
  return (days ? Number(days[1]) * 24 : 0) + (hours ? Number(hours[1]) : 0);
}

function isLikelyFeasibleTechJob(item) {
  const hay = `${item.title} ${item.description} ${(item.skills || []).join(" ")}`.toLowerCase();
  const blacklist = ["tăng review", "review map", "google map", "logo", "figma", "ui/ux", "chạy ads", "viết content", "ctv bán hàng", "thiết kế đồ họa", "dựng video"];
  if (blacklist.some((b) => hay.includes(b))) return false;
  const techSignals = ["java", "spring", "backend", "api", "rest", "mysql", "sql", "docker", "web", "website", "phần mềm", "app", "python", "node", "react", "tool", "bot", "telegram", "crawl", "scraping", "webhook", "excel", "csv", "automation", "lập trình", "hệ thống"];
  return techSignals.some((t) => hay.includes(t));
}

async function runOnce() {
  const allowed = await checkBrowserAgentPermission();
  if (!allowed) {
    console.log("[LocalAgent] CHƯA ĐƯỢC CẤP QUYỀN: Công tắc 'Tự thao tác trình duyệt' trên giao diện Web đang TẮT.");
    console.log("[LocalAgent] Vào mục 'Bộ quét & Chỉ số' trên Web -> bật 'Tự thao tác trình duyệt' rồi chạy lại.");
    return;
  }

  console.log(`[LocalAgent] Đã có quyền từ giao diện Web. Khởi chạy Chrome riêng khóa 2 domain | profile=${PROFILE_DIR}`);
  const context = await chromium.launchPersistentContext(PROFILE_DIR, {
    channel: "chrome",
    headless: HEADLESS,
    locale: "vi-VN",
    viewport: { width: 1280, height: 820 }
  });

  try {
    const page = context.pages()[0] || (await context.newPage());

    // HARD DOMAIN SANDBOX: Block top-level navigation outside allowed freelancer platforms
    await page.route("**/*", (route) => {
      const req = route.request();
      if (req.isNavigationRequest() && req.frame() === page.mainFrame()) {
        try {
          const host = new URL(req.url()).hostname.toLowerCase();
          if (!ALLOWED_DOCUMENT_HOSTS.has(host)) {
            console.warn(`[Sandbox] CHẶN điều hướng ngoài phạm vi: ${host}`);
            return route.abort("blockedbyclient");
          }
        } catch {
          return route.abort("blockedbyclient");
        }
      }
      return route.continue();
    });

    const rawJobs = await scrapeVlance(page);
    // Filter: still open, prioritize tightest remaining deadline, and feasible for our tech stack
    const ranked = rawJobs
      .map((j) => ({ job: j, deadlineHours: parseDeadlineHours(j.description) }))
      .filter((x) => x.deadlineHours !== -1 && isLikelyFeasibleTechJob(x.job))
      .sort((a, b) => a.deadlineHours - b.deadlineHours)
      .map((x) => x.job);

    console.log(`[LocalAgent] Lọc việc còn hạn sát & phù hợp năng lực: ${ranked.length}/${rawJobs.length} việc đạt chuẩn.`);
    await pushToBackend(ranked);
  } finally {
    await context.close();
  }
}

async function main() {
  if (!WATCH_MODE) {
    await runOnce();
    return;
  }
  console.log(`[LocalAgent] Chế độ chạy định kỳ mỗi ${INTERVAL_MIN} phút (+ jitter). Nhấn Ctrl+C để dừng.`);
  while (true) {
    try {
      await runOnce();
    } catch (err) {
      console.error("[LocalAgent] Lỗi lượt quét:", err.message);
    }
    const jitterMs = Math.floor(Math.random() * 60_000);
    const waitMs = INTERVAL_MIN * 60_000 + jitterMs;
    console.log(`[LocalAgent] Chờ ${(waitMs / 60000).toFixed(1)} phút tới lượt quét tiếp theo...`);
    await sleep(waitMs);
  }
}

main().catch((err) => {
  console.error("[LocalAgent] Lỗi nghiêm trọng:", err.message);
  process.exit(1);
});
