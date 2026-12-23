# Local Browser Agent (Khóa phạm vi vLance & Freelancer.com)

Trình duyệt tự động chạy trực tiếp trên máy Windows của bạn (dùng Chrome có sẵn qua Playwright), **chỉ được phép đọc trong 2 tên miền `vlance.vn` và `vn.freelancer.com`**, tuyệt đối không chạm màn hình/ứng dụng khác và không tự bấm gửi chào giá.

## Chạy nhanh (1 lệnh)
- **Quét 1 lần ngay (thấy cửa sổ Chrome tự cuộn đọc việc vLance):**
  ```powershell
  .\local-browser-agent\run-agent.ps1
  ```
- **Chạy nền không hiện cửa sổ:**
  ```powershell
  .\local-browser-agent\run-agent.ps1 -Headless
  ```
- **Chạy định kỳ mỗi 25 phút:**
  ```powershell
  .\local-browser-agent\run-agent.ps1 -Watch
  ```
