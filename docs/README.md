# THCBot – Tài liệu kỹ thuật & nghiệp vụ

Bot Discord viết bằng **Java 21 + Maven**, có 2 nhóm chức năng chính:

1. **Music** – phát nhạc từ YouTube vào voice channel, hạn chế tối đa việc bị YouTube chặn.
2. **Anti-Scam** – phát hiện & xử lý tin nhắn spam/lừa đảo (fake Nitro, Steam gift, tài khoản bị hack spam link…).

## Mục lục

| File | Nội dung | Loại |
|---|---|---|
| [01-architecture.md](01-architecture.md) | Cấu trúc package, phân lớp, luồng xử lý, quy tắc phụ thuộc | Rule cấu trúc code |
| [02-coding-conventions.md](02-coding-conventions.md) | Quy ước đặt tên, xử lý lỗi, logging, threading, test, git | Rule cấu trúc code |
| [03-music-business.md](03-music-business.md) | Lệnh nhạc, hàng đợi, quyền, giới hạn, trạng thái player | Nghiệp vụ |
| [04-youtube-anti-block.md](04-youtube-anti-block.md) | Chiến lược nguồn phát, cache, rate-limit, fallback để không bị chặn | Nghiệp vụ + kỹ thuật |
| [05-anti-scam.md](05-anti-scam.md) | Tín hiệu phát hiện, chấm điểm, hành động xử phạt, log cho mod | Nghiệp vụ |
| [06-config-deploy.md](06-config-deploy.md) | Cấu hình, secret, intents, triển khai, giám sát | Vận hành |

## Tech stack chuẩn

| Thành phần | Thư viện | Ghi chú |
|---|---|---|
| Discord API | `net.dv8tion:JDA` (v5/v6 mới nhất) | Slash command, voice |
| Audio engine | `dev.arbjerg:lavaplayer` | Fork được bảo trì của lavaplayer |
| YouTube source | `dev.lavalink.youtube:common` (youtube-source) | **Bắt buộc**, không dùng YouTube source có sẵn của lavaplayer (đã deprecated) |
| Lưu trữ | SQLite qua JDBC (`org.xerial:sqlite-jdbc`) + HikariCP | Đủ cho 1 instance; có thể đổi sang PostgreSQL |
| Cache | `com.github.ben-manes.caffeine:caffeine` | Cache search, fingerprint tin nhắn |
| Config | `.env` + `application.yml` (SnakeYAML/Jackson YAML) | |
| Logging | SLF4J + Logback | |
| Test | JUnit 5 + Mockito + AssertJ | Thay junit 3.8.1 hiện tại |

> [!IMPORTANT]
> Phiên bản cụ thể của JDA / lavaplayer / youtube-source thay đổi rất nhanh (đặc biệt youtube-source). Luôn kiểm tra release mới nhất trước khi code và mỗi khi nhạc bị lỗi. Xem [04-youtube-anti-block.md](04-youtube-anti-block.md).

## Nguyên tắc vàng

1. **Listener không chứa nghiệp vụ** – chỉ nhận event và chuyển cho service.
2. **Không bao giờ block gateway thread** của JDA.
3. **Mọi giới hạn (limit, threshold, cooldown) đều nằm trong config**, không hard-code.
4. **Anti-scam ưu tiên “xóa + timeout + báo mod”**, không tự động ban.
5. **Không commit token/cookie/OAuth refresh token** dưới bất kỳ hình thức nào.
