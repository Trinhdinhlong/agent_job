# Hướng dẫn Deploy Miễn Phí (0đ/tháng) — Freelance Co-pilot Agent

Dự án hỗ trợ 2 phương án deploy miễn phí 100%, đã chuẩn bị sẵn toàn bộ file cấu hình trong repo.

---

## Phương án A (Khuyên dùng cho chạy 24/7): Oracle Cloud Always Free VM
- **Tài nguyên miễn phí vĩnh viễn:** ARM Ampere (tối đa 4 OCPU / 24 GB RAM / 200 GB disk) — chạy **24/7 không ngủ**, không bị cold start, chạy nguyên `docker-compose.prod.yml` (MySQL 8 + Spring Boot + React Nginx + Backup).
- **Lưu ý:** Cần thẻ Visa/Master để xác minh lúc đăng ký (không trừ tiền ở gói Always Free).

### Các bước triển khai:
1. Tạo 1 VM Ubuntu 22.04/24.04 trên Oracle Cloud (mở Ingress port `3000` và `8080` trong VCN Security List).
2. SSH vào VM, clone repo và tạo `.env`:
   ```bash
   git clone <YOUR_REPO_URL> agent_job && cd agent_job
   cp .env.example .env
   nano .env # Điền MYSQL_PASSWORD, LLM_API_KEY, TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID, ADMIN_PASSWORD
   ```
3. Chạy 1 lệnh dựng toàn bộ stack:
   ```bash
   chmod +x scripts/deploy-oci-free.sh
   ./scripts/deploy-oci-free.sh
   ```
4. Truy cập React Control Plane tại `http://<PUBLIC_IP>:3000` (API health: `http://<PUBLIC_IP>:8080/actuator/health`).

---

## Phương án B (Không cần thẻ tín dụng): Vercel + Render Free + TiDB Cloud Serverless
Phù hợp để deploy ngay từ GitHub trong 5 phút, **0đ và không cần thẻ tín dụng**:

| Thành phần | Nền tảng Free | Hạn mức Free | File cấu hình sẵn |
|---|---|---|---|
| **Database (MySQL 8)** | **TiDB Cloud Serverless** | 5 GiB, 50M RU/tháng, tương thích MySQL 8 | Flyway tự chạy `V1`–`V5` |
| **Backend (Spring Boot)** | **Render Free** (hoặc **Koyeb Free**) | 512 MB RAM, Docker native | [render.yaml](../render.yaml) |
| **Frontend (React/Vite)** | **Vercel** (hoặc **Cloudflare Pages**) | Không giới hạn static SPA, HTTPS | [frontend/vercel.json](../frontend/vercel.json) |

### Các bước triển khai:
1. **Tạo DB trên TiDB Cloud Serverless (https://tidbcloud.com):**
   - Tạo 1 Serverless Cluster (Free) → tạo database `vlance_copilot` → copy `Host`, `Port (4000)`, `Username`, `Password`.
   - Chuỗi JDBC cho `DB_URL`:
     ```
     jdbc:mysql://<TIDB_HOST>:4000/vlance_copilot?sslMode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8
     ```
2. **Deploy Backend trên Render (https://render.com):**
   - Chọn **New → Blueprint** → trỏ vào repo GitHub (Render tự đọc `render.yaml`).
   - Điền các biến secret (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `LLM_API_KEY`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID`, `ADMIN_PASSWORD`, `ADMIN_API_KEY`).
   - Đợi `/actuator/health` trả `{"status":"UP"}` (Flyway tự động chạy `V1`→`V5`).
3. **Frontend React trên Vercel (đã deploy sẵn):**
   - Production URL hiện tại: `https://vlance-copilot-frontend.vercel.app`.
   - `render.yaml` đã cấu hình sẵn `CORS_ALLOWED_ORIGINS=https://vlance-copilot-frontend.vercel.app`.
   - Mở UI trên Vercel → trong hộp thoại đăng nhập, nhập `Backend URL` = `https://<your-service>.onrender.com`, `Tenant ID` = `1`, và `Admin API Key` (hoặc `Username/Password`).
4. **Giữ Render Free không bị ngủ (tùy chọn cho cron 25 phút):**
   - Tạo job miễn phí trên `cron-job.org` gọi `GET https://<your-backend>.onrender.com/actuator/health` mỗi 14 phút.
