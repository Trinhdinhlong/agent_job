import { chromium } from "playwright";

const BACKEND_URL = (process.env.BACKEND_URL || "http://localhost:8080").replace(/\/+$/, "");
const ADMIN_USERNAME = process.env.ADMIN_USERNAME || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "";
const POLL_MS = Number(process.env.STUDY_POLL_MS || 4000);
const MAX_PAGES = 5;

function cleanSearchQuery(raw) {
  let q = (raw || "").trim();
  const stripPhrases = [
    /mở trình duyệt/gi, /lướt web/gi, /lướt chrome/gi, /mở chrome/gi,
    /tự học/gi, /học thêm về/gi, /đi học về/gi, /học về/gi, /đọc về/gi,
    /tìm hiểu trên web/gi, /tìm hiểu về/gi, /nghiên cứu về/gi, /tìm trên mạng/gi,
    /lên mạng/gi, /giúp anh/gi, /giúp sếp/gi, /đi em/gi, /nhé/gi, /ạ/gi, /cho anh/gi
  ];
  for (const rx of stripPhrases) q = q.replace(rx, " ");
  q = q.replace(/\s+/g, " ").trim();
  if (!q) return raw.trim();
  // Exclude course-selling spam and bias toward real docs/guides
  if (q.split(/\s+/).length <= 3) {
    return `${q} tài liệu hướng dẫn -khóa -udemy -coursera`;
  }
  return `${q} -udemy -coursera -unica`;
}

const COURSE_SPAM_PATTERNS = [
  "udemy.com", "coursera.org", "edx.org", "unica.vn", "kyna.vn", "edumall.vn",
  "pluralsight.com", "skillshare.com", "datacamp.com", "mindx.edu.vn", "funix.edu.vn",
  "/course/", "/courses/", "khoa-hoc", "hoc-phi", "dang-ky-hoc", "trung-tam-dao-tao"
];

function isCourseOrSalesUrl(raw) {
  const lower = (raw || "").toLowerCase();
  return COURSE_SPAM_PATTERNS.some((p) => lower.includes(p));
}

if (!ADMIN_PASSWORD) {
  console.error("[StudyBrowser] Missing ADMIN_PASSWORD in environment.");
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

function isSafePublicUrl(raw) {
  try {
    const u = new URL(raw);
    if (u.protocol !== "http:" && u.protocol !== "https:") return false;
    const h = u.hostname.toLowerCase();
    if (h === "localhost" || h === "127.0.0.1" || h === "::1" || h.startsWith("192.168.")
        || h.startsWith("10.") || h.startsWith("169.254.") || h.endsWith(".local")) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

async function isHumanVerificationPage(page) {
  const txt = ((await page.evaluate(() => document.body?.innerText || "")) || "").toLowerCase();
  return txt.includes("verify you are human") || txt.includes("xác minh bạn là người")
      || txt.includes("just a moment") || txt.includes("captcha");
}

async function readPageSlowly(page, url) {
  if (!isSafePublicUrl(url)) {
    console.warn(`[StudyBrowser] Blocked unsafe/internal URL: ${url}`);
    return null;
  }
  console.log(`[StudyBrowser] Đang mở đọc: ${url}`);
  await page.goto(url, { waitUntil: "domcontentloaded", timeout: 25_000 });
  await page.waitForTimeout(1500);

  if (await isHumanVerificationPage(page)) {
    console.warn(`[StudyBrowser] Gặp xác minh con người tại ${url} — bỏ qua trang này (không vượt CAPTCHA).`);
    try {
      await api("POST", "/api/admin/ops/notify-human", {
        message: `[Trình duyệt tự học] Trang ${url} yêu cầu xác minh con người (CAPTCHA), em đã bỏ qua an toàn theo đúng nguyên tắc.`
      });
    } catch {}
    return null;
  }

  // Visible read-only deep scroll (never clicks forms/login/post)
  for (let i = 0; i < 8; i++) {
    await page.evaluate(() => window.scrollBy(0, Math.round(window.innerHeight * 0.9)));
    await page.waitForTimeout(900);
  }

  const data = await page.evaluate(() => {
    const clone = document.body.cloneNode(true);
    clone.querySelectorAll("script, style, nav, footer, header, noscript, iframe, aside").forEach((el) => el.remove());
    const main = clone.querySelector("article, main, .content, .post-content") || clone;
    const text = (main.innerText || "").replace(/\s+/g, " ").trim().slice(0, 9000);
    return { title: document.title || location.href, url: location.href, text };
  });

  if (!data.text || data.text.length < 80) return null;
  console.log(`[StudyBrowser] Đọc xong (${data.text.length} ký tự): ${data.title}`);
  return data;
}

async function runStudyTask(task) {
  const { department, agentCode, topicOrUrl } = task;
  console.log(`[StudyBrowser] Bắt đầu phiên tự học (${department} / ${agentCode}): ${topicOrUrl}`);

  const browser = await chromium.launch({
    channel: "chrome",
    headless: false,
    args: ["--disable-blink-features=AutomationControlled"]
  });
  const context = await browser.newContext({
    viewport: { width: 1280, height: 820 },
    locale: "vi-VN"
  });
  const page = await context.newPage();

  const collectedPages = [];
  try {
    if (/^https?:\/\//i.test(topicOrUrl)) {
      const p = await readPageSlowly(page, topicOrUrl);
      if (p) collectedPages.push(p);
    } else {
      const cleanQuery = cleanSearchQuery(topicOrUrl);
      const searchUrl = `https://html.duckduckgo.com/html/?q=${encodeURIComponent(cleanQuery)}`;
      console.log(`[StudyBrowser] Tìm nguồn web chuyên sâu cho: "${cleanQuery}"`);
      await page.goto(searchUrl, { waitUntil: "domcontentloaded", timeout: 25_000 });
      await page.waitForTimeout(1200);

      const rawLinks = await page.evaluate(() => {
        return Array.from(document.querySelectorAll(".result:not(.result--ad) a.result__a"))
          .map((a) => a.getAttribute("href") || "")
          .filter(Boolean)
          .slice(0, 12);
      });

      const urls = [];
      for (const href of rawLinks) {
        if (href.includes("duckduckgo.com/y.js") || href.includes("ad_provider=")) continue;
        let resolved = href;
        if (href.includes("uddg=")) {
          const m = href.match(/uddg=([^&]+)/);
          if (m) resolved = decodeURIComponent(m[1]);
        } else if (href.startsWith("//")) {
          resolved = "https:" + href;
        }
        if (resolved.includes("duckduckgo.com/y.js") || resolved.includes("ad_provider=")) continue;
        if (isCourseOrSalesUrl(resolved)) continue;
        if (isSafePublicUrl(resolved) && !urls.includes(resolved)) {
          urls.push(resolved);
        }
        if (urls.length >= MAX_PAGES) break;
      }

      for (const u of urls) {
        try {
          const p = await readPageSlowly(page, u);
          if (p) collectedPages.push(p);
        } catch (err) {
          console.warn(`[StudyBrowser] Bỏ qua ${u}: ${err.message}`);
        }
      }
    }

    const res = await api("POST", "/api/admin/study-browser/ingest", {
      department,
      agentCode,
      topic: topicOrUrl,
      pages: collectedPages
    });
    console.log(`[StudyBrowser] Hoàn tất nạp kiến thức:`, JSON.stringify({ saved: res.saved, pagesRead: res.pagesRead }));
  } finally {
    await browser.close();
  }
}

async function main() {
  console.log(`[StudyBrowser] Đã sẵn sàng (chế độ chỉ đọc Read-Only, tuần tự 1 phiên/lần).`);
  console.log(`[StudyBrowser] Backend: ${BACKEND_URL}`);
  console.log(`[StudyBrowser] Đang chờ Sếp bật /study_on và gửi /study <chủ đề hoặc link> trên Telegram...`);

  let busy = false;
  while (true) {
    if (!busy) {
      try {
        const st = await api("GET", "/api/admin/study-browser/state");
        if (st.allowed && st.pendingTask) {
          busy = true;
          try {
            await runStudyTask(st.pendingTask);
          } finally {
            busy = false;
          }
        }
      } catch (err) {
        busy = false;
        console.error(`[StudyBrowser] Lỗi vòng lặp: ${err.message}`);
      }
    }
    await new Promise((r) => setTimeout(r, POLL_MS));
  }
}

main();
