# THCBot

Bot Discord viết bằng **Java 21 + JDA 6** với 2 nhóm chức năng chính:

1. **Phát nhạc từ YouTube / SoundCloud / Bandcamp** — hỗ trợ cả link bài hát, link playlist và tìm kiếm từ khóa, tối ưu để hạn chế bị YouTube chặn.
2. **Chống spam & tin nhắn lừa đảo (Anti-Scam)** — phát hiện link phishing, domain giả mạo (typosquatting, homoglyph, punycode), link ẩn markdown, tài khoản bị hack spam hàng loạt nhiều kênh, kèm hệ thống log và xử lý an toàn cho Moderator.

---

## Tính năng nổi bật

### 🎶 Music & Playlist
- `/play <link|từ khóa> [shuffle] [next]`:
  - Hỗ trợ link video (`youtube.com/watch?v=...`, `youtu.be/...`, `/shorts/...`, `music.youtube.com`) — luôn bỏ qua `&t=` để phát **từ đầu** (muốn tua dùng `/seek`).
  - Hỗ trợ **link playlist** (`playlist?list=...`) và album YouTube Music: lọc bài lỗi/quá dài/trùng, hỗ trợ trộn bài (`shuffle`) và xóa nguyên playlist bằng `/remove scope:playlist`.
  - Link bài nằm trong playlist (`watch?v=...&list=...`): phát bài đó trước kèm nút **➕ Thêm cả playlist** (hiệu lực 60 giây).
  - Bỏ qua Mix/Radio tự động (`list=RD...`) và từ chối playlist riêng tư (`LL`, `WL`).
- **Hạn chế bị YouTube chặn**:
  - Dùng `dev.lavalink.youtube:v2` (đa InnerTube client có thứ tự ưu tiên đọc từ `config/application.yml`), loại bỏ YouTube source cũ của Lavaplayer.
  - Hỗ trợ OAuth2 (tài khoản phụ) và `poToken` + `visitorData` (có thể cập nhật runtime bằng `/admin potoken`).
  - Cache kết quả search (6h), metadata track (24h), playlist (1h); gộp các request trùng đang chạy; rate-limit toàn cục bằng token bucket.
  - **Circuit breaker**: tự ngắt gọi YouTube khi phát hiện lỗi chặn (`429`, `403`, `LOGIN_REQUIRED`, `Sign in to confirm`), tự fallback `/play <từ khóa>` sang SoundCloud (`scsearch:`) và báo cho owner.
- Hỗ trợ Discord **DAVE E2EE voice** qua `libdave-jvm` (`amd64` & `arm64`).
- Tự động rời kênh khi hết bài (`3m`), kênh trống (`1m`), hoặc pause quá lâu (`10m`).

### 🛡️ Anti-Scam / Anti-Spam
- Quét cả **tin nhắn mới** và **tin nhắn đã sửa** (`MessageUpdateEvent`), chạy hoàn toàn trong bộ nhớ (< 50ms).
- **11 rule chấm điểm**:
  - `blocklist-domain` (100đ, hard-block), `lookalike-domain` (70đ — phát hiện nhái thương hiệu `discord`/`steam`/`nitro`, homoglyph, punycode `xn--`), `masked-link` (50đ), `cross-channel-duplicate` (80đ — spam ≥ 3 kênh/60s), `rapid-duplicate` (40đ), `mass-mention` (30đ), `scam-keyword` (20–40đ), `invite-link` (25đ), `qr-image` (30đ), `first-message-link` (15đ), `new-account` (15đ, chỉ cộng khi có rule khác kích hoạt).
- **Xử lý theo mức điểm** (mỗi server có thể bật `strict` giảm ngưỡng 15đ):
  - `SUSPICIOUS` (30–59): chỉ gửi log vào kênh mod.
  - `LIKELY_SCAM` (60–89): xóa tin + timeout **10 phút** + log mod.
  - `SCAM` (≥ 90): xóa tin + xóa hàng loạt tin của user đó trong 2 phút gần nhất + timeout **24 giờ** + DM cảnh báo đổi mật khẩu/2FA + log mod.
- **Bảo vệ khi Ban**:
  - Bot **không bao giờ tự động ban** — ban chỉ thực hiện khi Moderator bấm nút trên tin log.
  - Kiểm tra thứ bậc role (cả role của Mod và Bot phải cao hơn mục tiêu; chặn tự ban, ban bot, ban chủ server).
  - **Xác nhận 2 bước** (ephemeral, hết hạn sau 60s) và tự khóa nút `Bỏ timeout` + `Ban` sau khi ban thành công.
  - Gửi thông báo ban ra kênh công khai cấu hình riêng cho từng server qua `/antiscam banchannel`.

---

## Tech Stack

| Thành phần | Công nghệ |
|---|---|
| Ngôn ngữ & Build | Java 21, Maven (`maven-shade-plugin`) |
| Discord API & Voice E2EE | JDA 6.7.0, `moe.kyokobot.libdave` 0.2.0 |
| Audio Engine | Lavaplayer 2.2.7 + `dev.lavalink.youtube:v2` 1.18.2 |
| Lưu trữ & Cache | SQLite (`sqlite-jdbc` + HikariCP), Caffeine Cache |
| Cấu hình & Log | `.env` + `config/application.yml` (SnakeYAML), SLF4J + Logback |
| Kiểm thử | JUnit 5, Mockito, AssertJ |

---

## Danh sách lệnh Slash

### Nhạc
| Lệnh | Mô tả | Quyền |
|---|---|---|
| `/play <query> [shuffle] [next]` | Phát bài hát, playlist hoặc tìm kiếm | Mọi người (`next`: DJ) |
| `/search <query>` | Tìm 5 kết quả và chọn từ menu | Mọi người |
| `/pause` · `/resume` | Tạm dừng / tiếp tục | Mọi người trong voice |
| `/skip` | Bỏ qua bài (người thêm/DJ: ngay lập tức; người khác: vote 50%) | Mọi người trong voice |
| `/stop` · `/leave` | Dừng phát, xóa hàng đợi và rời kênh | DJ |
| `/queue [page]` | Xem hàng đợi (phân trang 10 bài) | Mọi người |
| `/nowplaying` | Xem bài đang phát & tiến trình | Mọi người |
| `/remove <position> [scope]` | Xóa 1 bài (`track`) hoặc cả playlist (`playlist`) | Người thêm hoặc DJ |
| `/move <from> <to>` · `/shuffle` | Sắp xếp / trộn hàng đợi | DJ |
| `/loop <off\|track\|queue>` | Chế độ lặp | DJ |
| `/volume <0-150>` · `/seek <mm:ss>` | Chỉnh âm lượng / tua bài | DJ |

### Quản trị server & Chủ bot
| Lệnh | Mô tả | Quyền |
|---|---|---|
| `/antiscam status\|toggle\|strict` | Xem trạng thái, bật/tắt module, bật/tắt strict mode | Manage Server |
| `/antiscam logchannel [channel]` | Đặt kênh nhận log & nút xử lý mod | Manage Server |
| `/antiscam banchannel [channel]` | Đặt kênh gửi thông báo khi có thành viên bị ban | Manage Server |
| `/antiscam whitelist add\|remove` | Miễn trừ theo role hoặc kênh | Manage Server |
| `/antiscam domain allow\|block\|remove` | Danh sách domain riêng của server | Manage Server |
| `/antiscam test <text>` | Chạy thử bộ lọc chấm điểm (không xử phạt) | Manage Messages |
| `/musicconfig status\|djrole\|volume\|channel` | Cấu hình DJ role, âm lượng mặc định, kênh nhạc | Manage Server |
| `/admin health\|potoken` | Xem health bot, circuit breaker & cập nhật `poToken` | `OWNER_ID` |
| `/ping` · `/help` | Kiểm tra độ trễ & xem hướng dẫn | Mọi người |

---

## Cài đặt & Chạy nhanh

### 1. Chuẩn bị Discord Bot & `.env`
1. Tạo ứng dụng trên [Discord Developer Portal](https://discord.com/developers/applications).
2. Trong tab **Bot**, bật cả 2 **Privileged Gateway Intents**:
   - `SERVER MEMBERS INTENT`
   - `MESSAGE CONTENT INTENT`
3. Mời bot vào server (OAuth2 scopes: `bot`, `applications.commands`; quyền: `View Channels`, `Send Messages`, `Embed Links`, `Read Message History`, `Manage Messages`, `Moderate Members`, `Ban Members`, `Connect`, `Speak`) và kéo role của bot lên **trên** role thành viên thường.
4. Tạo file `.env` từ mẫu:
   ```bash
   cp .env.example .env
   ```
   Điền tối thiểu `DISCORD_TOKEN` (khuyến nghị điền thêm `OWNER_ID` và `DEV_GUILD_ID` khi test).

### 2. Chạy miễn phí bằng Docker (Oracle Cloud Always Free 1 OCPU / 4 GB ARM64 hoặc máy nhà)
File [Dockerfile](Dockerfile) và [docker-compose.yml](docker-compose.yml) hỗ trợ sẵn `amd64` và `arm64`, chạy 3 container nội bộ:
- **`thcbot`**: bot chính (đặt sẵn `-Xms1024m -Xmx1536m -XX:+AlwaysPreTouch` giữ RAM > 20% để không bị Oracle thu hồi máy idle), mount `./data` (SQLite DB), `./config`, `./logs` ra ngoài container.
- **`yt-cipher`**: giải mã `base.js` tự động khi YouTube đổi script.
- **`pot-provider`**: tự động sinh và làm mới `poToken` + `visitorData` mỗi 4 giờ cho client `WEB` (song song dự phòng cùng OAuth2).

```bash
docker compose up -d --build
docker compose logs -f
```

*(Lưu ý khi dùng Oracle Cloud Always Free: chọn Ubuntu 24.04 ARM64 `VM.Standard.A1.Flex` 1 OCPU / 4 GB RAM, không cần mở port ngoài SSH, và nên tạo Budget Alert mức 1 USD để yên tâm 0đ.)*

### 3. Build & chạy trực tiếp (Java 21 + Maven)

```bash
mvn clean test
mvn package -DskipTests
java -jar target/thcbot.jar
```

---

## Cấu trúc thư mục & Tài liệu chi tiết

```text
THCBot/
├── config/application.yml        # Cấu hình mặc định toàn bot
├── docs/                         # Tài liệu kiến trúc & nghiệp vụ chi tiết
│   ├── 01-architecture.md        # Cấu trúc package, quy tắc phụ thuộc, luồng xử lý
│   ├── 02-coding-conventions.md  # Quy ước code, threading, lỗi, logging, test
│   ├── 03-music-business.md      # Nghiệp vụ nhạc, hàng đợi, playlist, vote skip
│   ├── 04-youtube-anti-block.md  # Chiến lược hạn chế YouTube chặn
│   ├── 05-anti-scam.md           # Rule chống lừa đảo, chấm điểm, log mod
│   └── 06-config-deploy.md       # Biến môi trường, intents, vận hành
├── src/main/java/vn/thcbot/      # Mã nguồn chính
├── src/main/resources/           # application.yml fallback, logback, messages_vi, SQL migrations
├── src/test/                     # JUnit 5 tests & scam-samples
├── Dockerfile
└── docker-compose.yml
```
