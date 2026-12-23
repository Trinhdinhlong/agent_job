# Multi-Platform Freelance Co-pilot Agent (vLance.vn + vn.freelancer.com)

Backend Co-pilot bán tự động (Human-in-the-Loop) hỗ trợ quét, lọc rule cứng, chấm điểm 4 tiêu chí bằng AI, soạn chào giá qua `ContactGuardRegex` và quản lý job **vLance.vn** & **vn.freelancer.com** qua **Telegram Bot**.

> **Nguyên tắc an toàn bắt buộc:**
> Hệ thống **CHỈ đọc/quét** job công khai, kiểm duyệt rule cứng, phân tích & soạn nháp bằng AI rồi đẩy sang Telegram để người dùng duyệt và tự gửi. **KHÔNG** tự động bấm gửi chào giá hay chat trên nền tảng.

## Kiến trúc Multi-Platform (`com.copilot.vlance`)

- **`config`**: `CopilotProperties`, `SkillProfileProperties` (bind từ `skill-profile.yaml`), `RestClientConfig`
- **`domain`**: `JobEntity` (bảng `jobs`, unique constraint `(source, external_id)`), `JobSource` (`VLANCE`, `FREELANCER`), `JobStatus` (`NEW`, `FILTERED_OUT`, `SCORED`, `NOTIFIED`, `APPROVED`, `REJECTED`, `APPLIED`, `CHATTING`, `DONE`), `ProposalDraft`, `ScanLog`
- **`repository`**: `JobRepository`, `ProposalDraftRepository`, `ScanLogRepository`
- **`collector`**: Interface `PlatformJobCollector` (`source()`, `fetchNewJobs()`) với 2 adapter độc lập `VlanceCollector` & `FreelancerCollector` (Jsoup SSR ưu tiên + Playwright fallback chỉ đọc, rate limit & delay riêng từng sàn)
- **`filter`**:
  - `RuleBasedFilter`: quy đổi `USD -> VND` theo `usd_to_vnd_rate` (`25500`), lọc `blacklisted_keywords` và `min_budget_vnd` (`1,000,000 VNĐ`)
  - `ContactGuardRegex`: chặn cứng SĐT VN/quốc tế (kể cả lách luật dấu chấm/gạch ngang/chữ O/đọc số), email (`[at]`/`[dot]`/`a còng`), URL/domain ngoài, Zalo/Telegram/WhatsApp/FB/ib riêng
- **`ai` & `service`**:
  - `JobScoringService`: LLM JSON 4 tiêu chí (`skill_match 0-40`, `scope_clarity 0-25`, `effort_budget 0-20`, `risk 0-15`, tổng `0-100`). `<55` lưu DB, `>=55` đẩy Telegram.
  - `ProposalDraftService`: chỉ tự động soạn nháp khi `total_score >= 75`, chọn ngôn ngữ (`vi`/`en`) & template theo `source`, bắt buộc qua `ContactGuardRegex`.
  - `ClientReplyService`: xử lý `/reply <tin khách>` — phát hiện scope-creep và soạn nháp trả lời đã qua Guard.
- **`bot` & `scheduler`**: Telegram Webhook & Long Polling với inline buttons `[✅ Đã copy & Gửi]`, `[💸 Bỏ qua - Giá thấp]`, `[🚫 Bỏ qua - Sai tech]`; lịch quét 15–30 phút + jitter 1–5s.

## Chạy Local & Kiểm thử

```powershell
$env:JAVA_HOME = "E:\App\SDK\jdk-21.0.10"
mvn -B test
mvn spring-boot:run
```

## Chạy với Docker Compose (MySQL 8 + App)

```bash
cp .env.example .env
docker compose up --build -d
```
