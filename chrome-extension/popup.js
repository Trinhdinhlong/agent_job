const usernameEl = document.getElementById("username");
const passwordEl = document.getElementById("password");
const backendUrlEl = document.getElementById("backendUrl");
const onlyTechEl = document.getElementById("onlyTech");
const scanBtn = document.getElementById("scanBtn");
const openUiBtn = document.getElementById("openUiBtn");
const openItBtn = document.getElementById("openItBtn");
const openDataBtn = document.getElementById("openDataBtn");
const statusEl = document.getElementById("status");

function setStatus(type, text) {
  statusEl.className = `status ${type}`;
  statusEl.textContent = text;
}

chrome.storage.local.get(["username", "password", "backendUrl", "onlyTech"], (cfg) => {
  if (cfg.username) usernameEl.value = cfg.username;
  if (cfg.password) passwordEl.value = cfg.password;
  if (cfg.backendUrl) backendUrlEl.value = cfg.backendUrl;
  if (typeof cfg.onlyTech === "boolean") onlyTechEl.checked = cfg.onlyTech;
});

function saveSettings() {
  chrome.storage.local.set({
    username: usernameEl.value.trim() || "admin",
    password: passwordEl.value,
    backendUrl: (backendUrlEl.value.trim() || "http://localhost:8080").replace(/\/+$/, ""),
    onlyTech: onlyTechEl.checked
  });
}

openUiBtn.addEventListener("click", () => {
  chrome.tabs.create({ url: "https://vlance-copilot-frontend.vercel.app" });
});

openItBtn.addEventListener("click", () => {
  chrome.tabs.create({ url: "https://www.vlance.vn/viec-lam-freelance/cpath_cac-cong-viec-it-va-lap-trinh" });
});

openDataBtn.addEventListener("click", () => {
  chrome.tabs.create({ url: "https://www.vlance.vn/viec-lam-freelance/cpath_du-lieu-nhap-lieu-ai-data-ops_chash_nhap-du-lieu" });
});

// Function injected read-only into the active vlance.vn tab
function extractVlanceJobsInPage() {
  const results = [];
  const seenIds = new Set();

  function parseVndMin(raw) {
    if (!raw) return null;
    const cleaned = raw.replace(/\./g, "").replace(/,/g, "");
    const m = cleaned.match(/(\d{4,10})/);
    if (m) return Number(m[1]);
    const tr = raw.toLowerCase().match(/(\d+(?:[.,]\d+)?)\s*(?:triệu|tr)/);
    if (tr) return Math.round(parseFloat(tr[1].replace(",", ".")) * 1000000);
    return null;
  }

  function parseDeadlineHours(text) {
    const lower = (text || "").toLowerCase();
    if (lower.includes("hết hạn") || lower.includes("đã đóng")) return -1;
    const d = lower.match(/(\d+)\s*ngày/);
    const h = lower.match(/(\d+)\s*giờ/);
    if (!d && !h) return 9999;
    return (d ? Number(d[1]) * 24 : 0) + (h ? Number(h[1]) : 0);
  }

  // Anchor bottom-up on each small element containing `ID: <digits>` so cards never merge
  const idNodes = Array.from(document.querySelectorAll("span, div, p, strong, small, li"))
    .filter((el) => {
      if (el.children.length > 2) return false;
      const own = (el.textContent || "").trim();
      return own.length <= 200 && /\bID:\s*\d{4,10}\b/i.test(own);
    });

  function isJobDetailAnchor(a, jobId) {
    const href = a.getAttribute("href") || "";
    const label = (a.textContent || "").trim();
    if (label.length < 8) return false;
    if (/\(\d+\)\s*$/.test(label)) return false;
    if (href.includes("/viec-lam-freelance") || href.includes("/viec-lam-toan-thoi-gian") || href.includes("/viec-lam-ban-thoi-gian")) return false;
    if (/dang-du-an|nang-cap|huong-dan|khach-hang|freelancer\/|ky-nang/i.test(href)) return false;
    return href.includes("/du-an/") || href.includes("/viec-lam/") || href.includes(jobId);
  }

  for (const idEl of idNodes) {
    const idMatch = (idEl.textContent || "").trim().match(/\bID:\s*(\d{4,10})\b/i);
    if (!idMatch) continue;
    const jobId = idMatch[1];
    if (seenIds.has(jobId)) continue;

    // Walk up from the ID badge to find the smallest enclosing card with a single job ID and a detail link
    let card = idEl.parentElement;
    let jobAnchor = null;
    for (let depth = 0; depth < 8 && card; depth++) {
      const cardText = (card.innerText || "").replace(/\s+/g, " ").trim();
      const allIdsInCard = cardText.match(/ID:\s*\d{4,10}/gi) || [];
      if (allIdsInCard.length > 1) {
        // Went too high (merged multiple cards); stop
        card = null;
        break;
      }
      const anchors = Array.from(card.querySelectorAll("a[href]"));
      const found = anchors.find((a) => isJobDetailAnchor(a, jobId));
      if (found) {
        jobAnchor = found;
        break;
      }
      card = card.parentElement;
    }

    if (!card || !jobAnchor) continue;
    seenIds.add(jobId);

    const text = (card.innerText || "").replace(/\s+/g, " ").trim();
    const rawHref = jobAnchor.getAttribute("href") || "";
    const fullUrl = rawHref.startsWith("http")
      ? rawHref
      : `https://www.vlance.vn${rawHref.startsWith("/") ? "" : "/"}${rawHref}`;
    const title = (jobAnchor.textContent || "").trim().replace(/\s+/g, " ");
    const budgetMatch = text.match(/([\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr)(?:\s*-\s*[\d.,]+\s*(?:đ|vnđ|vnd|triệu|tr))?)/i);
    const budgetRaw = budgetMatch ? budgetMatch[1].trim() : "Thỏa thuận";

    const skills = Array.from(card.querySelectorAll("a[href*='ky-nang'], span.tag, a.tag, a.skill-item, span.badge"))
      .map((s) => (s.textContent || "").trim())
      .filter((s) => s.length > 0 && s.length <= 32 && !/^ID:/i.test(s))
      .slice(0, 8);

    results.push({
      source: "VLANCE",
      externalId: `vlance:${jobId}`,
      title,
      url: fullUrl,
      description: text.slice(0, 800),
      currency: "VND",
      budgetRaw,
      budgetMin: parseVndMin(budgetRaw),
      language: "vi",
      skills,
      _deadlineHours: parseDeadlineHours(text)
    });
  }
  return results;
}

function isFeasibleJob(j) {
  const hay = `${j.title} ${j.description} ${(j.skills || []).join(" ")}`.toLowerCase();
  const blacklist = [
    "tăng review", "review map", "google map", "logo", "figma", "ui/ux",
    "chạy ads", "viết content", "ctv bán hàng", "thiết kế đồ họa", "dựng video"
  ];
  if (blacklist.some((b) => hay.includes(b))) return false;
  const signals = [
    // IT / Lập trình / Automation
    "java", "spring", "backend", "api", "rest", "mysql", "sql", "docker",
    "web", "website", "phần mềm", "app", "python", "node", "react", "tool",
    "bot", "telegram", "crawl", "scraping", "webhook", "automation",
    "lập trình", "hệ thống", "code",
    // Nhập dữ liệu / AI Data Ops / Bảng tính
    "nhập dữ liệu", "nhập liệu", "data entry", "ai data", "data ops",
    "gán nhãn", "data labeling", "annotation", "xử lý dữ liệu", "nhập data",
    "thu thập dữ liệu", "tổng hợp dữ liệu", "chuyển đổi dữ liệu",
    "excel", "csv", "google sheet", "bảng tính"
  ];
  return signals.some((t) => hay.includes(t));
}

scanBtn.addEventListener("click", async () => {
  saveSettings();
  const username = usernameEl.value.trim() || "admin";
  const password = passwordEl.value.trim();
  const backendUrl = (backendUrlEl.value.trim() || "http://localhost:8080").replace(/\/+$/, "");

  if (!password) {
    setStatus("err", "Vui lòng nhập Mật khẩu quản trị (ADMIN_PASSWORD).");
    return;
  }

  scanBtn.disabled = true;
  setStatus("info", "Đang đọc danh sách việc trên tab vLance hiện tại...");

  try {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (!tab?.id || !tab.url || !tab.url.includes("vlance.vn")) {
      setStatus("err", "Hãy mở trang danh sách việc trên vlance.vn trước khi bấm nút này.");
      return;
    }

    const [{ result: rawJobs }] = await chrome.scripting.executeScript({
      target: { tabId: tab.id },
      func: extractVlanceJobsInPage
    });

    const all = Array.isArray(rawJobs) ? rawJobs : [];
    if (all.length === 0) {
      setStatus("err", "Không tìm thấy thẻ công việc nào trên trang này. Hãy cuộn xuống danh sách việc rồi bấm lại.");
      return;
    }

    const openJobs = all
      .filter((j) => j._deadlineHours !== -1)
      .sort((a, b) => a._deadlineHours - b._deadlineHours);
    const expiredCount = all.length - openJobs.length;

    const filtered = onlyTechEl.checked ? openJobs.filter(isFeasibleJob) : openJobs;
    const nonMatchCount = openJobs.length - filtered.length;

    const payload = filtered.slice(0, 30).map(({ _deadlineHours, ...job }) => job);
    if (payload.length === 0) {
      setStatus(
        "info",
        `Đọc được ${all.length} tin trên trang nhưng không có tin nào gửi về:\n` +
        `- Đã hết hạn chào giá: ${expiredCount}\n` +
        `- Không khớp IT / Nhập dữ liệu: ${nonMatchCount}\n` +
        `(Hãy mở trang 1 mục IT & Lập trình hoặc Nhập dữ liệu bên dưới để lấy việc còn hạn).`
      );
      return;
    }

    const resp = await fetch(`${backendUrl}/api/admin/jobs/import`, {
      method: "POST",
      credentials: "omit",
      headers: {
        "Content-Type": "application/json",
        "Authorization": "Basic " + btoa(`${username}:${password}`)
      },
      body: JSON.stringify(payload)
    });

    if (resp.status === 401) {
      setStatus("err", "Sai tài khoản hoặc mật khẩu quản trị (401). Hãy kiểm tra lại ADMIN_PASSWORD trong file .env.");
      return;
    }
    if (resp.status === 403) {
      const errText = await resp.text();
      setStatus("err", `Bị từ chối quyền truy cập (HTTP 403): ${errText}`);
      return;
    }
    if (!resp.ok) {
      const errText = await resp.text();
      setStatus("err", `Lỗi máy chủ (HTTP ${resp.status}): ${errText}`);
      return;
    }

    const summary = await resp.json();
    setStatus(
      "ok",
      `Thành công! Đọc ${all.length} tin (bỏ ${expiredCount} hết hạn, ${nonMatchCount} ngoài ngành), gửi ${summary.received} việc:\n` +
      `- Chấm điểm mới: ${summary.scored}\n` +
      `- Soạn sẵn chào giá: ${summary.drafted}\n` +
      `- Bỏ qua trùng: ${summary.skippedDuplicate}\n` +
      `- Lọc bỏ (rule backend): ${summary.filteredOut}`
    );
  } catch (err) {
    setStatus("err", `Lỗi: ${err instanceof Error ? err.message : String(err)}`);
  } finally {
    scanBtn.disabled = false;
  }
});
