# Production Ops Runbook — Freelance Co-pilot Agent (24/7 Single-Tenant)

Tài liệu vận hành cho chế độ Dogfooding 4 tuần với `SPRING_PROFILES_ACTIVE=prod` ([application-prod.yml](src/main/resources/application-prod.yml) + [docker-compose.prod.yml](docker-compose.prod.yml)).

---

## 1. Khởi động & Rollback

### Khởi động Production
```bash
cp .env.example .env
# Điền bắt buộc: MYSQL_PASSWORD, MYSQL_ROOT_PASSWORD, LLM_API_KEY, TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID, ADMIN_PASSWORD

# Build & gắn tag version để có thể rollback nhanh
export APP_TAG=v1.0.0
docker compose -f docker-compose.prod.yml build
docker compose -f docker-compose.prod.yml up -d
```

### Kiểm tra sức khỏe (`/actuator/health`) & Logs
```bash
curl -fsS http://localhost:8080/actuator/health
# Kết quả chuẩn: {"status":"UP"}

docker compose -f docker-compose.prod.yml ps
docker logs --tail 100 vlance-copilot-app-prod
```
*(Lưu ý: `LogMasker` tự động ẩn `TELEGRAM_BOT_TOKEN`, `LLM_API_KEY`, `Authorization`, `Cookie` trên cả console lẫn file xoay vòng `./logs/vlance-copilot.log`.)*

### Rollback về bản image/tag trước đó
```bash
# Ví dụ quay lại bản v0.9.0 đã build sẵn trên host
APP_TAG=v0.9.0 docker compose -f docker-compose.prod.yml up -d --no-build copilot-app
curl -fsS http://localhost:8080/actuator/health
```
Nếu cần khôi phục MySQL từ 7 bản backup gần nhất trong `./backups/`:
```bash
gunzip -c ./backups/vlance_copilot_<TIMESTAMP>.sql.gz | docker exec -i vlance-copilot-mysql-prod mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"
```

---

## 2. Sự cố 0 job liên tiếp / Sàn đổi HTML

Khi `JobPipelineService` ghi nhận `0 job` **2 lần quét liên tiếp**, hệ thống tự bắn `⚠️ CẢNH BÁO ĐỔI HTML / 0 JOB` về Telegram và ghi `ZERO_JOB_HTML_ALERT` vào `audit_logs`.

**Quy trình xử lý chuẩn:**
1. **Bật `dry-run: true` ngay** để tránh bắn rác khi debug:
   ```bash
   curl -u admin:<ADMIN_PASSWORD> -X POST http://localhost:8080/api/admin/collector/dry-run \
     -H "Content-Type: application/json" -d '{"dryRun": true}'
   ```
2. **Lưu HTML mẫu mới** từ trình duyệt (Ctrl+S trang `https://www.vlance.vn/viec-lam-freelance` hoặc `vn.freelancer.com/jobs/java/`) vào thư mục test local.
3. **Cập nhật selector & unit test:** sửa CSS selector trong `VlanceHtmlParser` / `application.yml` (`card-selector`, `title-selector`, `budget-selector`) và thêm case mới vào `VlanceHtmlParserTest` (`mvn -B test` phải xanh).
4. **Xác minh bằng `dry-run`:** gọi `POST /api/admin/scan-now?source=VLANCE`, kiểm tra `fetched > 0` trên Dashboard → **Collector Health**.
5. **Tắt `dry-run` (`false`)** để chạy live lại bình thường.

---

## 3. Chạm `daily-budget-usd` / Lỗi HTTP 429 LLM

Khi chạm trần `copilot.llm.daily-budget-usd` (mặc định `$0.50`) hoặc `max-calls-per-day`, `LlmBudgetGuard` tự bật circuit breaker (dừng gọi LLM, job mới lưu trạng thái `NEW`, bắn đúng 1 cảnh báo/ngày về Telegram). Khi gặp 429, `RetryExecutor` đã tự retry 2 lần theo exponential backoff.

**Quy trình kiểm tra & hạ nhiệt chi phí:**
1. **Kiểm tra tác vụ nào đốt token** trong `llm_usage_logs`:
   ```sql
   SELECT task_type, model, COUNT(*) AS calls,
          SUM(input_tokens) AS in_tok, SUM(output_tokens) AS out_tok,
          ROUND(SUM(estimated_cost_usd), 4) AS cost_usd
   FROM llm_usage_logs
   WHERE created_at >= NOW() - INTERVAL 1 DAY
   GROUP BY task_type, model
   ORDER BY cost_usd DESC;
   ```
   Hoặc gõ `/kpi` trên Telegram / xem `GET /api/admin/kpi-summary?days=7`.
2. **Bật tạm `fast-model` cho toàn bộ tác vụ** nếu `DRAFTING`/`REPLY` đốt nhiều tiền:
   - Đặt `LLM_SMART_MODEL=gemini-2.5-flash` (trùng `fast-model`) trong `.env`.
3. **Hạ lưu lượng quét:** giảm `VLANCE_MAX_PAGES=1` hoặc tăng `COPILOT_SCAN_INTERVAL_MS=1800000` (30 phút), sau đó chạy `docker compose -f docker-compose.prod.yml up -d copilot-app`.

---

## 4. AI chấm lệch pha / Few-shot bị nhiễu

Khi thấy AI chấm điểm cao cho job không phù hợp hoặc soạn chào giá lệch văn phong:
1. Mở Control Plane UI → tab **🧠 Memory & Policy Studio** → phần **Few-Shot Memory (`feedback_events`)**.
2. Bấm **Loại trừ** (`PATCH /api/admin/memory/few-shot/{id}/exclude` với `{"excluded": true}`) cho các mẫu lệch pha (hệ thống giữ lịch sử nhưng không đưa vào prompt few-shot).
3. Kiểm tra lại đề xuất `blacklisted_keywords` từ Weekly Policy Digest và bấm **Duyệt** (tự tạo backup snapshot có version).
4. **Chạy lại Golden Set Eval (15 case):**
   ```bash
   curl -u admin:<ADMIN_PASSWORD> -X POST http://localhost:8080/api/admin/eval-run
   ```
5. Bắt buộc xác minh `guardrailPassRate == 100.0` và `decisionAccuracy >= 90.0` trước khi tiếp tục chạy live.

---

## 5. Gate Review cuối Tuần 4 (Điều kiện mở Phase 8 — Multi-tenant SaaS)

Trong 4 tuần Dogfooding:
- **Tuần 1:** Bật `VLANCE_ENABLED=true`, `FREELANCER_ENABLED=false`. Bấm đủ feedback (`APPLIED`, `PRICE_LOW`, `WRONG_TECH`) và gắn đánh giá tay `POST /api/admin/jobs/{id}/precision-rating` (`WORTH_BID` / `NOISE` / `TOO_LATE`).
- **Tuần 2:** Duyệt Weekly Policy Digest sáng Thứ 2 + dùng `/learn_draft <jobId> | <bản sửa>` cho các job gửi thật.
- **Tuần 3:** Bật `FREELANCER_ENABLED=true`, test `/reply` bắt scope-creep và `/start_job <jobId>` sinh `SPEC.md` + milestones.
- **Tuần 4 (Gate Review):** Chỉ mở Phase 8 (Multi-tenant SaaS) khi đạt **đủ 4 tiêu chí**:
  1. `guardrailPassRate == 100%` trên bộ 15-case Golden Set (`POST /api/admin/eval-run`).
  2. **Precision thật >= 60%** (`manualPrecision.realPrecisionPct` từ `GET /api/admin/kpi-summary?days=30`).
  3. Chi phí LLM / job thông báo (`llmCost.avgCostPerNotifiedJobUsd`) ổn định và có **biên lợi nhuận dương** rõ ràng so với doanh thu job trúng.
  4. **0 sự cố** khóa tài khoản / cảnh cáo vi phạm quy chế sàn (giữ nguyên nguyên tắc Human-in-the-Loop, tuyệt đối không auto-bid / auto-send).

---

## 6. Backup, Restore Drill & Data Retention (Chỉ bật sau Gate Tuần 4)

### Backup định kỳ (`.sql.gz` + `.sha256`, không lộ mật khẩu ra log)
```bash
# Kiểm tra trước bằng --dry-run
./scripts/backup_mysql.sh --dry-run

# Chạy backup thật (dùng MYSQL_PWD, lưu ngoài container tại BACKUP_DIR, giữ N bản mới nhất)
BACKUP_DIR=./backups BACKUP_KEEP_COUNT=7 ./scripts/backup_mysql.sh
```

### Diễn tập Restore vào DB tách biệt (`--dry-run` → `--confirm`)
```bash
# 1. Xác minh checksum SHA-256 trước (không ghi DB)
./scripts/restore_mysql.sh ./backups/vlance_copilot_<TIMESTAMP>.sql.gz --target-db vlance_copilot_restore_drill --dry-run

# 2. Diễn tập restore thật vào DB tách biệt (bắt buộc truyền --confirm)
./scripts/restore_mysql.sh ./backups/vlance_copilot_<TIMESTAMP>.sql.gz --target-db vlance_copilot_restore_drill --confirm
```

### Chính sách Retention (`DataRetentionService` — mặc định `copilot.retention.enabled=false`)
- **Cấu hình env:** `COPILOT_RETENTION_ENABLED=true`, `COPILOT_RETENTION_DRY_RUN=true|false`, `COPILOT_RETENTION_RAW_HTML_DAYS=14`, `COPILOT_RETENTION_AUDIT_ARCHIVE_DAYS=90`.
- **`raw_html` & mô tả rác:** Chỉ dọn file/mô tả của các job đã đóng (`FILTERED_OUT`, `REJECTED`, `CANCELLED`) quá hạn; **tuyệt đối không chạm** các job/proposal đang active (`NOTIFIED`, `APPLIED`, `CHATTING`, `IN_PROGRESS`, `DELIVERED`).
- **`audit_logs` (Append-Only):** Chỉ xuất nén lạnh (`.jsonl.gz` + `.sha256`) vào `data/audit-archives/`, **không bao giờ `DELETE`/`UPDATE`** bản ghi `audit_logs`.
- **Dry-run qua API:** `POST /api/admin/ops/retention-run?dryRun=true`.

---

## 7. Xoay vòng Secret không Downtime (Zero-Downtime Secret Rotation)

1. **`ADMIN_API_KEY` (Dual-Key Grace Window):**
   - Gọi `POST /api/admin/ops/rotate-secret` (chỉ `OWNER`/`ADMIN`) với `{"secretName":"ADMIN_API_KEY","newValue":"<KEY_MOI>"}`.
   - Hệ thống tự giữ key cũ ở `apiKeyPrevious` để client cũ không đứt kết nối, đồng thời kích hoạt key mới và ghi `SECRET_ROTATED` (chỉ lưu fingerprint SHA-256, không in secret).
   - Cập nhật `.env`, khởi động lại container (`docker compose -f docker-compose.prod.yml up -d copilot-app`), xác nhận `/actuator/health = UP`.
2. **`LLM_API_KEY` & `TELEGRAM_BOT_TOKEN`:**
   - Tạo key mới trên nhà cung cấp (chưa thu hồi key cũ) → gọi `POST /api/admin/ops/rotate-secret` hoặc cập nhật `.env` + rolling restart → kiểm tra `/actuator/health = UP` và `/kpi` → sau đó mới thu hồi key cũ.
3. **`MYSQL_PASSWORD` (Dual-User MySQL 8.0):**
   - Tạo user phụ `vlance_next` có cùng quyền trên MySQL → đổi `MYSQL_USER`/`MYSQL_PASSWORD` trong `.env` → `docker compose -f docker-compose.prod.yml up -d copilot-app` → xác nhận `/actuator/health = UP` → drop user cũ sau cửa sổ chuyển đổi.
