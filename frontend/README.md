# Co-pilot Agent — React Control Plane (`frontend/`)

Giao diện quản trị tách riêng bằng **React 19 + Vite 6 + TypeScript**, giao tiếp với Spring Boot backend qua `/api/admin/**` (Human-in-the-Loop, không auto-bid/auto-apply/auto-send).

## Các màn hình
- **Jobs Triage:** Lọc job, xem/copy/sửa proposal draft (`EDITED_PROPOSAL`), đổi trạng thái, chấm `WORTH_BID`/`NOISE`/`TOO_LATE`, khởi tạo Delivery Workspace.
- **Collectors & KPI:** Theo dõi 7d KPI, 28d Gate Review, bật/tắt `DRY-RUN`, nút `Scan Now` có xác nhận.
- **`/goal` Planner:** Tạo mục tiêu tìm việc (TTL, max đổi/ngày), kích hoạt thích nghi `0-job` / `NOISE + DRAFT`.
- **Policy & YAML Diff:** Tạo `DRAFT`, xem danh sách `config_versions`, **Diff YAML** giữa 2 phiên bản, **Approve & Activate** (chạy Golden Set Eval), **Rollback**.
- **Audit & Ops:** Nhật ký `audit_logs` chỉ đọc (`before_hash`/`after_hash`), Retention Dry-Run, Zero-Downtime Secret Rotation (`OWNER`/`ADMIN`).
- **Delivery Workspaces:** Quản lý milestone, `%` tiến độ, ghi chú bàn giao qua `ContactGuardRegex`, copy tóm tắt bàn giao.

## Chạy local dev
```bash
cd frontend
npm install
npm run dev
# Mở http://localhost:3000 (Vite tự proxy /api và /actuator sang http://localhost:8080)
```

## Chạy bằng Docker Compose (Production)
```bash
docker compose -f docker-compose.prod.yml up -d --build
# Frontend: http://localhost:3000 | Backend Health: http://localhost:8080/actuator/health
```
