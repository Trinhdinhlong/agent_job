import { chromium } from "playwright";

/**
 * Scoped Local Browser Agent (Human-in-the-Loop)
 * ----------------------------------------------
 * Security & Scope Guardrails:
 * 1. HARD DOMAIN ALLOWLIST: Navigates ONLY within `vlance.vn` and `vn.freelancer.com`.
 *    Any navigation to other domains is aborted at the Playwright network layer.
 * 2. STRICTLY READ-ONLY: Never submits bids, never clicks payment/send buttons, never edits profiles.
 * 3. CAPTCHA / ANTI-BOT STOP: If a CAPTCHA or "Verify you are human" challenge appears,
 *    stops immediately and notifies the user (NEVER attempts to solve or bypass).
 * 4. ISOLATED CONTEXT: Never touches Windows desktop apps, local files, or user's personal Chrome tabs.
 */

const ALLOWED_DOCUMENT_HOSTS = new Set([
  "vlance.vn",
  "www.vlance.vn",
  "vn.freelancer.com",
  "www.vn.freelancer.com"
]);

const VLANCE_URLS = [
  "https://www.vlance.vn/viec-lam-freelance/it-va-lap-trinh",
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

function randomDelay(minMs = 1500, maxMs = 3800) {
  return sleep(Math.floor(minMs + Math.random() * (maxMs - minMs)));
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
  const bodyText = await page.evaluate(() => (document.body?.innerText || "").slice(0, 2000).toLowerCase());
  const markers = [
    "verify you are human",
    "checking your browser",
    "just a moment...",
    "cf-turnstile",
    "g-recaptcha",
    "hcaptcha"
  ];
  return markers.some((m) => bodyText.includes(m));
}

async function humanScroll(page) {
  for (let i = 0; i < 4; i++) {
    await page.mouse.wheel(0, 420 + Math.floor(Math.random() * 250));
    await sleep(600 + Math.floor(Math.random() * 500));
  }
}

async function scrapeVlance(page) {
  const collected = new Map();

  for (const url of VLANCE_URLS) {
    console.log(`[LocalAgent] Đang mở (chỉ đọc): ${url}`);
    try {
      const resp = await page.goto(url, { waitUntil: "domcontentloaded", timeout: 25000 });
      await randomDelay(1800, 3200);

      if (await detectChallenge(page)) {
        console.warn("[LocalAgent] PHÁT HIỆN XÁC MINH NGƯỜI THẬT (CAPTCHA/Cloudflare) — tự dừng an toàn, không vượt tường lửa.");
        return { jobs: Array.from(collected.values()), blockedByChallenge: true };
      }

      if (resp && resp.status() >= 400) {
        console.warn(`[LocalAgent] Trang trả HTTP ${resp.status()} tại ${url}`);
        continue;
      }

      await humanScroll(page);

      const rawJobs = await page.evaluate(() => {
        const results = [];
        const links = Array.from(document.querySelectorAll('a[href*="/du-an/"], a[href*="/viec-lam/"]'));
        const seen = new Set();

        for (const a of links) {
          const href = a.getAttribute("href") || "";
          const title = (a.textContent || "").trim().replace(/\s+/g, " ");
          if (!title || title.length < 10 || seen.has(href)) continue;
          seen.add(href);

          const fullUrl = href.startsWith("http") ? href : `https://www.vlance.vn${href.startsWith("/") ? "" : "/"}${href}`;
          const card = a.closest("div.job-item, div.fr-item, article, li, div.row, div") || a.parentElement;
          const cardText = (card?.innerText || "").replace(/\s+/g, " ").trim();

          const budgetMatch = cardText.match(/([\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr)(?:\s*-\s*[\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr))?)/i);
          const budgetRaw = budgetMatch ? budgetMatch[1].trim() : "Thỏa thuận";

          const skills = Array.from(card?.querySelectorAll("a[href*='ky-nang'], span.tag, a.tag, span.badge") || [])
            .map((el) => (el.textContent || "").trim())
            .filter((s) => s.length > 0 && s.length <= 32)
            .slice(0, 8);

          results.push({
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
        const extId = extractExternalId(item.url, item.title);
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
    await randomDelay(2000, 4000);
  }

  return { jobs: Array.from(collected.values()).slice(0, 25), blockedByChallenge: false };
}

async function pushToBackend(jobs) {
  if (!jobs.length) {
    console.log("[LocalAgent] Không có job mới để gửi về Backend.");
    return;
  }

  const headers = { "Content-Type": "application/json" };
  if (ADMIN_API_KEY) {
    headers["X-Admin-Key"] = ADMIN_API_KEY;
  } else {
    headers["Authorization"] = "Basic " + Buffer.from(`${ADMIN_USERNAME}:${ADMIN_PASSWORD}`).toString("base64");
  }

  const resp = await fetch(`${BACKEND_URL}/api/admin/jobs/import`, {
    method: "POST",
    headers,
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
  console.log(`[LocalAgent] Khởi chạy trình duyệt khóa phạm vi (chỉ vlance.vn & vn.freelancer.com) | headless=${HEADLESS}`);
  const browser = await chromium.launch({
    channel: "chrome",
    headless: HEADLESS,
    args: ["--disable-blink-features=AutomationControlled"]
  });

  try {
    const context = await browser.newContext({
      locale: "vi-VN",
      viewport: { width: 1280, height: 820 }
    });
    const page = await context.newPage();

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

    const { jobs, blockedByChallenge } = await scrapeVlance(page);
    if (blockedByChallenge) {
      console.log("[LocalAgent] Đã dừng an toàn do gặp CAPTCHA. Hãy mở Chrome cá nhân để xác minh nếu cần.");
      return;
    }

    await pushToBackend(jobs);
  } finally {
    await browser.close();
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
