# BÁO CÁO TỔNG KẾT CUỐI TUẦN 1 — DOGFOODING (vLance Co-pilot Agent)

- **Chu kỳ đánh giá:** Ngày 1 – Ngày 7 (từ `<YYYY-MM-DD>` đến `<YYYY-MM-DD>`)
- **Môi trường & cấu hình:** `profile=prod`, `dry-run=false`, `vlance.enabled=true`, `freelancer.enabled=false`, `daily-budget-usd=0.5`, `allowed-chat-id=<MASKED>`
- **Trạng thái Guardrails:** Human-in-the-loop (100% copy/gửi tay), `LogMasker` sạch (`0` sự cố lộ token/secret), `0` cảnh báo khóa/vi phạm tài khoản vLance.

---

## 1. KPI Tổng hợp (từ `GET /api/admin/kpi-summary?days=7` & `/kpi`)

| Chỉ số | Giá trị thực tế | Ghi chú / Nguồn |
| :--- | :--- | :--- |
| Jobs `fetched` / `deduped` | `<số>` / `<số>` | Tỷ lệ trùng lặp: `<%>` |
| Jobs `filtered_out` | `<số>` | Rớt ở RuleBasedFilter (blacklist / min_budget) |
| Jobs `scored` / `notified` | `<số>` / `<số>` | Ngưỡng notify hiện tại: `<điểm>` |
| Jobs `applied` / `chatting` | `<số>` / `<số>` | Khách mở chat: `<số>` |
| Jobs `rejected` (`PRICE_LOW` / `WRONG_TECH` / `OTHER`) | `<tổng>` (`<a>` / `<b>` / `<c>`) | Bắt buộc bấm đủ lý do |
| `ContactGuardRegex` blocked | `<số>` | Case lách luật SĐT/email/link/zalo bị chặn |
| `SCOPE_CREEP` từ `/reply` | `<số>` | Tỷ lệ tin phát sinh ngoài đề bài |
| Streak `0 job` cao nhất | `<số>` lần | Kèm thời điểm xảy ra (nếu có) |
| `circuitBreakerTripped` | `YES / NO` | Số ngày chạm trần `daily-budget-usd` |

---

## 2. Precision thật (Đánh giá thủ công)

- **Tổng số job đã gắn nhãn (`WORTH_BID` / `NOISE` / `TOO_LATE`):** `<n>`
  - `WORTH_BID`: `<w>` | `NOISE`: `<x>` | `TOO_LATE`: `<y>`
- **Công thức:** $\text{Precision}_{\text{thật}} = \frac{W}{W + X + Y}$ (hoặc $\frac{W}{W + X}$ nếu tách riêng `TOO_LATE` vì trễ nhịp bid)
- **Kết quả:** `<%>` *(Mục tiêu Gate cuối Tuần 4: >= 60%)*
- **Đối chiếu `precisionProxy` từ API:** `<%>` *(Ghi rõ độ lệch nếu AI chấm cao nhưng thực tế `NOISE` hoặc `TOO_LATE`)*

---

## 3. Chi phí LLM & Đơn giá / Job

- **Tổng chi phí 7 ngày:** `<$>` (`totalCalls`: `<số>`, `fastModel` vs `smartModel`)
- **Chi phí trung bình / ngày:** `<$>` (so với trần `0.5 USD/ngày`)
- **Chi phí / job `notified`:** $\text{Cost}_{\text{per\_notified}} = \frac{\text{TotalCost}}{\max(1, \text{Notified})}$ = `<$>`
- **Chi phí / job `applied`:** `<$>` *(nếu có job trúng/doanh thu, ghi thêm biên lợi nhuận tạm tính)*
- **Điểm đốt token lớn nhất:** `<SCORING / DRAFTING / REPLY>` (nguyên nhân: mô tả dài / chưa dedupe / retry 429).

---

## 4. Lỗi gặp phải & Xử lý (theo `RUNBOOK.md`)

| Thời điểm | Loại lỗi (`COLLECTOR` / `LLM` / `TELEGRAM` / `DB` / `GUARDRAIL`) | Ảnh hưởng | Cách đã xử lý & trạng thái (`FIXED` / `OPEN`) |
| :--- | :--- | :--- | :--- |
| `<YYYY-MM-DD HH:mm>` | `<mô tả ngắn>` | `<mất mẻ quét / trễ notify>` | `<đã cập nhật selector / hạ max-pages / tắt mẫu few-shot>` |

---

## 5. Đề xuất chỉnh `skill-profile.yaml` cho Tuần 2 *(Chỉ đề xuất — duyệt tay qua Policy Studio / version mới)*

- **Thêm vào `blacklisted_keywords`:** `<từ khóa 1>`, `<từ khóa 2>` *(căn cứ top lý do `WRONG_TECH` lặp lại >= 2 lần)*
- **Điều chỉnh ngân sách / ngưỡng:**
  - `min_budget_vnd`: `<hiện tại>` → `<đề xuất>`
  - `score_threshold_notify`: `<hiện tại>` → `<đề xuất>` (nếu `NOISE` nhiều)
  - `score_threshold_draft`: `<hiện tại>` → `<đề xuất>`
- **Few-shot & Văn phong:**
  - Loại khỏi `include_in_few_shot`: `<danh sách job_id lệch pha>`
  - Danh sách job cần chạy `/learn_draft <jobId> | <bản sửa>` trong Tuần 2: `<job_ids>`
- **Quyết định chuyển sang Tuần 2:** `GO_TUNE` / `HOLD_FIX_BUG` *(chưa bật `freelancer.enabled=true` cho đến khi vLance ổn định).*
