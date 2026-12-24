import { chromium } from "playwright";

const BACKEND_URL = (process.env.BACKEND_URL || "http://localhost:8080").replace(/\/+$/, "");
const ADMIN_USERNAME = process.env.ADMIN_USERNAME || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "";
const POLL_MS = Number(process.env.STUDY_POLL_MS || 4000);
const MAX_PAGES = 3;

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

  // Visible read-only scroll (never clicks forms/login/post)
  for (let i = 0; i < 4; i++) {
    await page.evaluate(() => window.scrollBy(0, Math.round(window.innerHeight * 0.85)));
    await page.waitForTimeout(1100);
  }

  const data = await page.evaluate(() => {
    const clone = document.body.cloneNode(true);
    clone.querySelectorAll("script, style, nav, footer, header, noscript, iframe").forEach((el) => el.remove());
    const text = (clone.innerText || "").replace(/\s+/g, " ").trim().slice(0, 4500);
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
      const searchUrl = `https://html.duckduckgo.com/html/?q=${encodeURIComponent(topicOrUrl)}`;
      console.log(`[StudyBrowser] Tìm nguồn web cho chủ đề: ${topicOrUrl}`);
      await page.goto(searchUrl, { waitUntil: "domcontentloaded", timeout: 25_000 });
      await page.waitForTimeout(1200);

      const rawLinks = await page.evaluate(() => {
        return Array.from(document.querySelectorAll("a.result__a"))
          .map((a) => a.getAttribute("href") || "")
          .filter(Boolean)
          .slice(0, 6);
      });

      const urls = [];
      for (const href of rawLinks) {
        let resolved = href;
        if (href.includes("uddg=")) {
          const m = href.match(/uddg=([^&]+)/);
          if (m) resolved = decodeURIComponent(m[1]);
        } else if (href.startsWith("//")) {
          resolved = "https:" + href;
        }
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
