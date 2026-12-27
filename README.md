# TeamAlarm — Hệ Thống Đặt Lịch, Công Việc & Nhắc Nhở Nhóm Thời Gian Thực

TeamAlarm là ứng dụng Client–Server chạy trên **1 cổng duy nhất (`8080`)**, sử dụng **Java 25 + WebSocket (`/ws`) + PostgreSQL (24 bảng chuẩn 3NF)**.

- **Backend (`TeamAlarm/`)**: Java 25, Javalin 6 (Jetty nhúng), WebSocket `/ws` xử lý đồng bộ lịch/nhóm/task/poll/báo thức realtime, `ReminderScheduler` quét lịch nền, HikariCP + PostgreSQL JDBC.
- **Frontend (`TeamAlarmWeb/`)**: React 19 + TypeScript + Vite + Tailwind CSS v4 (đóng vai trò WebSocket Client, đã build sẵn nhúng vào `TeamAlarm/src/main/resources/web/`).

---

## 1. Cấu trúc thư mục

```text
DALTM_nhom/
├── TeamAlarm/          # Backend Java 25 + Maven Wrapper (./mvnw) + SQL schema 3NF
├── TeamAlarmWeb/       # Mã nguồn Frontend React (WebSocket Client)
├── Dockerfile          # Multi-stage Docker image (chạy non-root user)
├── docker-compose.yml  # Chạy trọn bộ PostgreSQL 16 + TeamAlarm
└── .env.example        # Mẫu biến môi trường cho production
```

---

## 2. Hướng dẫn chạy (dành cho chấm bài / demo)

### Cách 1: Chạy nhanh bằng Docker Compose (Khuyên dùng — không cần cài Java/PostgreSQL)
```bash
cp .env.example .env
# Sửa DB_PASSWORD và AUTH_TOKEN_SECRET (>= 32 ký tự) trong file .env
docker compose up -d --build
```
Mở trình duyệt tại: `http://localhost:8080`

### Cách 2: Chạy trực tiếp trên máy local (yêu cầu Java 25 & PostgreSQL 16+)
1. Tạo database và user trong PostgreSQL (khớp cấu hình mặc định trong `TeamAlarm/src/main/resources/db.properties`):
   ```sql
   CREATE USER teamalarm WITH PASSWORD '123456';
   CREATE DATABASE group_scheduler_db OWNER teamalarm;
   ```
2. Khởi chạy server (lần đầu thêm `--seed-demo` để tạo sẵn 24 bảng + dữ liệu mẫu):
   ```bash
   cd TeamAlarm
   ./mvnw compile exec:java -Dexec.args="--seed-demo"
   ```
   *(Các lần chạy sau chỉ cần `./mvnw compile exec:java` để giữ nguyên dữ liệu đã tạo.)*
3. Mở trình duyệt tại: `http://localhost:8080`

**Tài khoản mẫu (khi chạy `--seed-demo`, mật khẩu chung `123456`):**
| Username | Vai trò hệ thống | Vai trò trong nhóm mẫu |
| --- | --- | --- |
| `alice` | `SUPER_ADMIN` | `OWNER` |
| `bob` | `USER` | `ADMIN` |
| `carol` | `USER` | `EDITOR` |
| `dave` | `USER` | `VIEWER` |

*(Ghi chú: Chỉ cần chạy `cd TeamAlarmWeb && npm install && npm run dev` trên cổng `5173` nếu muốn sửa code giao diện React với hot-reload.)*

---

## 3. Triển khai lên Internet (Production & Bảo mật)

### Cơ chế bảo mật tích hợp sẵn
- **Xác thực & phiên:** Mật khẩu băm **BCrypt**; token ký **HMAC-SHA256** lưu trong cookie `HttpOnly; SameSite=Lax; Secure` (bắt buộc `AUTH_TOKEN_SECRET >= 32` ký tự khi `APP_ENV=production`); đổi/đặt lại mật khẩu tự vô hiệu mọi phiên cũ.
- **Quên mật khẩu (OTP Email):** Gửi mã OTP 6 chữ số (lưu băm HMAC-SHA256, hiệu lực 10 phút, tối đa 5 lần nhập sai, cooldown 60s, chống dò tài khoản). Ở `development` nếu chưa bật SMTP sẽ log OTP ra console server; ở `production` yêu cầu `MAIL_ENABLED=true`.
- **Ảnh đại diện (PostgreSQL):** Upload file PNG/JPG/WebP (≤ 5 MB) kèm modal cắt & zoom vuông 1:1; server kiểm tra magic bytes, resize 256×256 lưu bảng `user_avatars` (`BYTEA`), phục vụ qua `GET /api/users/{id}/avatar` (yêu cầu đăng nhập, `ETag`/`304`), đồng bộ realtime qua WebSocket `USER_PROFILE_UPDATED`.
- **Link & Mã mời nhóm (`/join/:code`):** Tạo link/mã mời cấu hình vai trò, hạn dùng, giới hạn lượt dùng, thu hồi; xem trước công khai, khóa `FOR UPDATE` chống vượt lượt dùng đồng thời.
- **Xuất / Nhập `.ics` & Secret iCal Feed:** Hỗ trợ chuẩn RFC 5545 (`RRULE`, `VALARM`), nhập `.ics` có xem trước & chống trùng, link bí mật đồng bộ trực tiếp sang Google/Apple Calendar.
- **Giao diện Spatial UI/UX & 3D "Chrono Orbit":** Phong cách Linear / Apple Spatial hỗ trợ cả Sáng & Tối, kính mờ & chiều sâu nhiều lớp; đồng hồ quỹ đạo 3D tương tác (Three.js thuần lazy-loaded cục bộ, 100% tuân thủ CSP, không tải CDN ngoài) trên Trang chủ, màn Xác thực, **Focus Zen 3D** toàn màn hình và **Chuông Báo thức 3D** kèm fallback SVG/CSS cho máy yếu; tích hợp công tắc tắt 3D / giảm chuyển động và nút **"Xem thử Báo thức 3D"** ngay trong Cài đặt.
- **Báo thức nâng cao & DND:** 5 kiểu chuông Web Audio API, âm lượng 0–100%, lặp chuông tới khi ACK/Snooze, khung giờ Không làm phiền (DND) cho phép Ping khẩn vượt DND và lọc thông báo theo nhóm (đồng bộ đa thiết bị qua `USER_PREFERENCES_UPDATED`).
- **Trợ lý AI Gemini mở rộng:** Tóm tắt lịch Hôm nay / 7 ngày tới (kèm fallback phân tích nhanh cục bộ khi chưa bật Gemini), gợi ý checklist cho Task và trích xuất Action Items từ ghi chú cuộc họp.
- **Chống tấn công mạng:** Kiểm tra `Origin` trên WebSocket `/ws` chống CSWSH (`ALLOWED_ORIGINS`); giới hạn tần suất (Rate Limit) đăng nhập/đăng ký/AI; 100% truy vấn dùng `PreparedStatement` chống SQL Injection.
- **HTTP Security Headers:** `Content-Security-Policy`, `Strict-Transport-Security` (HSTS), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`.
- **An toàn vận hành:** Chặn `--seed-demo` ở `APP_ENV=production`; container Docker chạy bằng user không có quyền root (`teamalarm`); hỗ trợ SSL tới PostgreSQL (`sslmode=require`).

### Deploy lên Render / Railway / Fly.io (tự động cấp HTTPS/WSS)
1. Tạo PostgreSQL service trên nền tảng cloud và lấy `DATABASE_URL`.
2. Deploy Web Service từ `Dockerfile` gốc với các biến môi trường:
   - `APP_ENV=production`
   - `DATABASE_URL=<postgres://...>` (tự bật `sslmode=require` cho host cloud)
   - `AUTH_TOKEN_SECRET=<chuỗi ngẫu nhiên >= 32 ký tự, tạo bằng: openssl rand -base64 48>`
   - `ALLOWED_ORIGINS=https://<ten-mien-cua-ban>`
   - `TRUST_PROXY=true`
   - `ADMIN_USERNAME`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` (tự tạo tài khoản `SUPER_ADMIN` đầu tiên)
   - *(Tùy chọn)* `GEMINI_API_KEY`, `MAIL_ENABLED=true` + `MAIL_SMTP_*`
3. Health check path: `/api/health`
