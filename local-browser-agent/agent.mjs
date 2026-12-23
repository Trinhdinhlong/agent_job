import { chromium } from "playwright";
import fs from "node:fs";
import path from "node:path";
import readline from "node:readline";
import { fileURLToPath } from "node:url";

/**
 * Scoped Local Browser Agent (Human-in-the-Loop + Self-Learning Selectors)
 * ------------------------------------------------------------------------
 * 1. HARD DOMAIN ALLOWLIST: Main-frame navigation locked ONLY to `vlance.vn` and `vn.freelancer.com`.
 * 2. WEB UI PERMISSION GATE: Checks `GET /api/admin/browser-agent/permission` before launching Chrome.
 * 3. STRICT REAL-JOB EXTRACTION: Anchors on real job cards (with `ID: <num>` and real detail URLs,
 *    never sidebar category links like `/viec-lam-freelance/...` or titles ending in `(1234)`).
 * 4. SELF-LEARNING MEMORY (`learned-memory.json`): Learns real IT/Programming category URLs from
 *    vLance's sidebar and tracks which URLs yield the highest number of valid IT jobs.
 * 5. HUMAN-IN-THE-LOOP ON VERIFICATION: Pauses and notifies Telegram + Web Chat if verification appears.
 */

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PROFILE_DIR = path.join(__dirname, ".chrome-profile");
const MEMORY_FILE = path.join(__dirname, "learned-memory.json");

const ALLOWED_DOCUMENT_HOSTS = new Set([
  "vlance.vn",
  "www.vlance.vn",
  "vn.freelancer.com",
  "www.vn.freelancer.com"
]);

const DEFAULT_START_URL = "https://www.vlance.vn/viec-lam-freelance";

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

function randomDelay(minMs = 1500, maxMs = 3200) {
  return sleep(Math.floor(minMs + Math.random() * (maxMs - minMs)));
}

function loadMemory() {
  try {
    if (fs.existsSync(MEMORY_FILE)) {
      return JSON.parse(fs.readFileSync(MEMORY_FILE, "utf8"));
    }
  } catch {
    // ignore corrupt memory
  }
  return { learnedCategoryUrls: [], stats: {} };
}

function saveMemory(mem) {
  try {
    fs.writeFileSync(MEMORY_FILE, JSON.stringify(mem, null, 2), "utf8");
  } catch (err) {
    console.warn("[LocalAgent] Không lưu được learned-memory.json:", err.message);
  }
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

async function fetchBrowserAgentState() {
  const resp = await fetch(`${BACKEND_URL}/api/admin/browser-agent/permission`, {
    method: "GET",
    headers: buildAuthHeaders()
  });
  if (!resp.ok) {
    throw new Error(`Không kiểm tra được quyền tự thao tác từ Backend (HTTP ${resp.status})`);
  }
  return resp.json();
}

async function ackBrowserScan(status) {
  try {
    await fetch(`${BACKEND_URL}/api/admin/browser-agent/ack`, {
      method: "POST",
      headers: buildAuthHeaders(),
      body: JSON.stringify({ status })
    });
  } catch {
    // ignore ack network errors
  }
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
  const techSignals = ["java", "spring", "backend", "api", "rest", "mysql", "sql", "docker", "web", "website", "phần mềm", "app", "python", "node", "react", "tool", "bot", "telegram", "crawl", "scraping", "webhook", "excel", "csv", "automation", "lập trình", "hệ thống", "code"];
  return techSignals.some((t) => hay.includes(t));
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
    await page.mouse.wheel(0, 460 + Math.floor(Math.random() * 240));
    await sleep(550 + Math.floor(Math.random() * 400));
  }
}

async function extractRealVlanceJobsFromPage(page) {
  return page.evaluate(() => {
    const results = [];
    const seenIds = new Set();

    // Strategy 1: Anchor strictly on actual vLance job cards containing `ID: <digits>`
    const allElements = Array.from(document.querySelectorAll("div, article, li"));
    for (const el of allElements) {
      const text = (el.innerText || "").replace(/\s+/g, " ").trim();
      if (text.length < 40 || text.length > 2600) continue;

      const idMatch = text.match(/ID:\s*(\d{4,10})/i);
      if (!idMatch) continue;
      const jobId = idMatch[1];
      if (seenIds.has(jobId)) continue;

      // Find the real job detail link inside this card (exclude category/filter links)
      const anchors = Array.from(el.querySelectorAll("a[href]"));
      const jobAnchor = anchors.find((a) => {
        const href = a.getAttribute("href") || "";
        const label = (a.textContent || "").trim();
        if (label.length < 10) return false;
        if (/\(\d+\)\s*$/.test(label)) return false; // skip category counts like "Lập trình web (15457)"
        if (href.includes("/viec-lam-freelance")) return false;
        if (/dang-du-an|nang-cap|huong-dan|khach-hang|freelancer\//i.test(href)) return false;
        return href.includes("/du-an/") || href.includes("/viec-lam/") || href.includes(jobId);
      });

      if (!jobAnchor) continue;
      seenIds.add(jobId);

      const rawHref = jobAnchor.getAttribute("href") || "";
      const fullUrl = rawHref.startsWith("http")
        ? rawHref
        : `https://www.vlance.vn${rawHref.startsWith("/") ? "" : "/"}${rawHref}`;

      const title = (jobAnchor.textContent || "").trim().replace(/\s+/g, " ");
      const budgetMatch = text.match(/([\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr)(?:\s*-\s*[\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr))?)/i);
      const budgetRaw = budgetMatch ? budgetMatch[1].trim() : "Thỏa thuận";

      const skills = Array.from(el.querySelectorAll("a[href*='ky-nang'], span.tag, a.tag, a.skill-item, span.badge"))
        .map((s) => (s.textContent || "").trim())
        .filter((s) => s.length > 0 && s.length <= 32 && !/^ID:/i.test(s))
        .slice(0, 8);

      results.push({
        externalId: `vlance:${jobId}`,
        title,
        url: fullUrl,
        budgetRaw,
        description: text.slice(0, 800),
        skills
      });
    }
    return results;
  });
}

async function discoverItCategoryUrls(page) {
  return page.evaluate(() => {
    const targets = ["lập trình web", "viết phần mềm theo yêu cầu", "việc lập trình khác", "it và lập trình"];
    const found = [];
    for (const a of Array.from(document.querySelectorAll("a[href*='/viec-lam-freelance']"))) {
      const txt = (a.textContent || "").trim().toLowerCase();
      const href = a.getAttribute("href") || "";
      if (targets.some((t) => txt.includes(t)) && href) {
        const full = href.startsWith("http") ? href : `https://www.vlance.vn${href.startsWith("/") ? "" : "/"}${href}`;
        if (!found.includes(full)) found.push(full);
      }
    }
    return found.slice(0, 3);
  });
}

async function ensureHumanPassedIfNeeded(page, url, resp) {
  const needsHuman = (resp && resp.status() === 403) || (await detectChallenge(page));
  if (!needsHuman) return true;

  const alertMsg =
    `[Cần xác minh thủ công] vLance yêu cầu xác minh tại ${url}. ` +
    `Agent đã tạm dừng — hãy hoàn tất trên cửa sổ Chrome rồi nhấn Enter trong terminal để tiếp tục.`;
  console.warn("[LocalAgent] " + alertMsg);
  await notifyHumanOnTelegram(alertMsg);

  if (HEADLESS || !process.stdin.isTTY) {
    return false;
  }
  await waitForHumanEnter("\n>>> Sau khi bạn thấy danh sách việc vLance trên cửa sổ Chrome, nhấn ENTER để tiếp tục: ");
  await randomDelay(1000, 1800);
  return !(await detectChallenge(page));
}

async function scrapeVlance(page, memory) {
  const collected = new Map();

  // Step 1: Open main listing or learned IT category URLs
  let urlsToVisit = memory.learnedCategoryUrls && memory.learnedCategoryUrls.length > 0
    ? [...memory.learnedCategoryUrls]
    : [DEFAULT_START_URL];

  console.log(`[LocalAgent] Đang mở trang vLance: ${urlsToVisit[0]}`);
  const firstResp = await page.goto(urlsToVisit[0], { waitUntil: "domcontentloaded", timeout: 25000 });
  await randomDelay(1500, 2600);
  if (!(await ensureHumanPassedIfNeeded(page, urlsToVisit[0], firstResp))) {
    return [];
  }

  // Self-learning: discover & remember real IT category URLs from sidebar if not yet learned
  if (!memory.learnedCategoryUrls || memory.learnedCategoryUrls.length === 0) {
    const discovered = await discoverItCategoryUrls(page);
    if (discovered.length > 0) {
      memory.learnedCategoryUrls = discovered;
      saveMemory(memory);
      console.log(`[LocalAgent] Đã tự học ${discovered.length} đường dẫn danh mục IT trên vLance:`, discovered);
      urlsToVisit = discovered;
    }
  }

  for (const url of urlsToVisit) {
    try {
      if (page.url() !== url) {
        console.log(`[LocalAgent] Đang quét danh mục IT: ${url}`);
        const resp = await page.goto(url, { waitUntil: "domcontentloaded", timeout: 25000 });
        await randomDelay(1500, 2600);
        if (!(await ensureHumanPassedIfNeeded(page, url, resp))) break;
      }

      await humanScroll(page);
      const rawJobs = await extractRealVlanceJobsFromPage(page);

      for (const item of rawJobs) {
        if (!collected.has(item.externalId)) {
          collected.set(item.externalId, {
            source: "VLANCE",
            externalId: item.externalId,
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
      memory.stats[url] = { lastRunAt: new Date().toISOString(), realJobsFound: rawJobs.length };
      saveMemory(memory);
      console.log(`[LocalAgent] Đọc được ${rawJobs.length} việc thật tại ${url} (tổng unique: ${collected.size})`);
      if (collected.size >= 25) break;
    } catch (err) {
      console.warn(`[LocalAgent] Lỗi đọc ${url}: ${err.message}`);
    }
    await randomDelay(1800, 3200);
  }

  return Array.from(collected.values()).slice(0, 30);
}

async function pushToBackend(jobs) {
  if (!jobs.length) {
    console.log("[LocalAgent] Không có việc phù hợp mới để gửi về Backend.");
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

async function runOnce() {
  const state = await fetchBrowserAgentState();
  if (!state.allowed) {
    console.log("[LocalAgent] CHƯA ĐƯỢC CẤP QUYỀN: Công tắc 'Tự thao tác trình duyệt' trên giao diện Web đang TẮT.");
    console.log("[LocalAgent] Vào mục 'Bộ quét & Chỉ số' trên Web -> bật 'Tự thao tác trình duyệt' rồi chạy lại.");
    return;
  }

  const memory = loadMemory();
  console.log(`[LocalAgent] Đã có quyền từ giao diện Web. Khởi chạy Chrome khóa 2 domain | profile=${PROFILE_DIR}`);
  const context = await chromium.launchPersistentContext(PROFILE_DIR, {
    channel: "chrome",
    headless: HEADLESS,
    locale: "vi-VN",
    viewport: { width: 1280, height: 820 }
  });

  try {
    const page = context.pages()[0] || (await context.newPage());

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

    const rawJobs = await scrapeVlance(page, memory);
    const ranked = rawJobs
      .map((j) => ({ job: j, deadlineHours: parseDeadlineHours(j.description) }))
      .filter((x) => x.deadlineHours !== -1 && isLikelyFeasibleTechJob(x.job))
      .sort((a, b) => a.deadlineHours - b.deadlineHours)
      .map((x) => x.job);

    console.log(`[LocalAgent] Lọc việc thật còn hạn sát & phù hợp năng lực: ${ranked.length}/${rawJobs.length} việc đạt chuẩn.`);
    for (const j of ranked.slice(0, 5)) {
      console.log(`  - [${j.externalId}] ${j.title} | ${j.budgetRaw} | ${j.url}`);
    }
    await pushToBackend(ranked);
    await ackBrowserScan(`Hoàn tất: đọc ${rawJobs.length} tin vLance, chọn ${ranked.length} việc phù hợp còn hạn sát.`);
  } finally {
    await context.close();
  }
}

async function main() {
  if (!WATCH_MODE) {
    await runOnce();
    return;
  }
  console.log(`[LocalAgent] Chế độ lắng nghe nút 'Quét vLance (Trình duyệt)' trên Web (kiểm tra mỗi 5s) + quét định kỳ ${INTERVAL_MIN} phút.`);
  let lastAutoScanAt = 0;
  while (true) {
    try {
      const state = await fetchBrowserAgentState();
      const now = Date.now();
      const dueAuto = state.allowed && (now - lastAutoScanAt >= INTERVAL_MIN * 60_000);
      if (state.allowed && (state.scanRequested || dueAuto)) {
        await runOnce();
        lastAutoScanAt = Date.now();
      }
    } catch (err) {
      console.error("[LocalAgent] Lỗi vòng lắng nghe:", err.message);
    }
    await sleep(5000);
  }
}

main().catch((err) => {
  console.error("[LocalAgent] Lỗi nghiêm trọng:", err.message);
  process.exit(1);
});
