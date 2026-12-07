# 02 – Quy ước code

## 1. Ngôn ngữ & build

- Java **21** (`maven.compiler.release=21`), dùng `record`, `sealed`, `switch` pattern khi phù hợp.
- Build fat-jar bằng `maven-shade-plugin`; main class `vn.thcbot.App`.
- Thêm repo `https://maven.lavalink.dev/releases` cho youtube-source và `https://jitpack.io` nếu cần.

## 2. Đặt tên

| Loại | Quy ước | Ví dụ |
|---|---|---|
| Package | lowercase, số ít | `vn.thcbot.antiscam.rule` |
| Class | PascalCase, hậu tố theo vai trò | `PlayCommand`, `MusicService`, `GuildSettingsRepository`, `MassMentionRule` |
| Method | camelCase, động từ | `enqueue()`, `evaluate()` |
| Hằng số | UPPER_SNAKE | `MAX_EMBED_FIELDS` |
| Tên lệnh slash | lowercase, tiếng Anh, ngắn | `/play`, `/skip`, `/antiscam config` |
| Rule ID | kebab-case | `cross-channel-duplicate` |
| Config key | kebab-case trong yml | `max-queue-size` |

## 3. Code style

- 4 space, tối đa 120 ký tự/dòng, 1 class public/file.
- Field `private final` mặc định; tránh setter. Model dùng `record`.
- Không trả `null` từ method public → dùng `Optional` hoặc collection rỗng.
- Không dùng `System.out.println` → dùng SLF4J logger.
- Chuỗi hiển thị cho user đặt trong `messages_vi.properties`, không viết thẳng trong code.
- Embed chỉ tạo qua `EmbedFactory` (màu: success `#2ECC71`, error `#E74C3C`, info `#3498DB`, warning `#F1C40F`).

## 4. Threading (rất quan trọng)

| # | Rule |
|---|---|
| T1 | **Không bao giờ** gọi `.complete()` hay blocking I/O trên thread event của JDA. Dùng `.queue()` / `.submit()`. |
| T2 | Slash command xử lý > 1s (load nhạc, query DB) phải `deferReply()` **ngay đầu** – Discord timeout sau 3 giây. |
| T3 | Việc nặng (tải blocklist, HTTP) chạy trên `ExecutorService` riêng, đặt tên thread (`antiscam-worker-%d`). |
| T4 | State theo guild (`GuildMusicManager`) lưu trong `ConcurrentHashMap<Long, ...>`, dùng `computeIfAbsent`. |
| T5 | `TrackScheduler` dùng `LinkedBlockingDeque` hoặc đồng bộ hóa trên chính nó; không expose list nội bộ ra ngoài (trả bản copy). |
| T6 | Callback của lavaplayer (`onTrackEnd`…) chạy trên thread của lavaplayer – không gọi Discord API blocking ở đó. |

## 5. Xử lý lỗi

- Phân loại exception:
  - `UserFacingException` (thông báo thân thiện, không log stacktrace): "Bạn phải vào voice channel trước".
  - `SourceUnavailableException`: nguồn nhạc lỗi/bị chặn → kích hoạt circuit breaker.
  - Lỗi khác: log `ERROR` kèm `guildId`, `userId`, `command`; trả user "Đã có lỗi xảy ra, mã lỗi: `<id>`".
- `CommandRegistry` bọc mọi `execute()` trong try/catch – một lệnh lỗi không được làm sập listener.
- Thất bại của Discord REST (`ErrorResponseException`) phải xử lý tường minh các mã thường gặp: `UNKNOWN_MESSAGE` (đã bị xóa), `MISSING_PERMISSIONS`.

## 6. Logging

- Format: `timestamp level [thread] logger - [guild=..., user=...] message` (dùng MDC).
- Mức log:
  - `DEBUG`: chi tiết load track, điểm từng rule.
  - `INFO`: bot start, join/leave voice, hành động anti-scam.
  - `WARN`: YouTube trả lỗi, rate-limit, rule xử lý chậm.
  - `ERROR`: exception không mong đợi.
- **Không log**: token, cookie, OAuth token, toàn văn tin nhắn của user ở mức INFO (chỉ log rút gọn ≤ 100 ký tự khi bị đánh dấu scam).

## 7. Test

- Bắt buộc unit test cho: mọi `DetectionRule`, `UrlExtractor`, tính điểm `AntiScamService`, `TrackScheduler` (loop, shuffle, remove), `SearchCache`, `RateLimiter`.
- Rule test theo dạng bảng (`@ParameterizedTest`) với mẫu scam thật (đã ẩn danh) trong `src/test/resources/scam-samples/`.
- Không gọi YouTube/Discord thật trong unit test; mock `AudioPlayerManager`, JDA.
- Coverage mục tiêu: ≥ 80% cho `antiscam`, ≥ 60% cho `music`.

## 8. Git

- Branch: `main` (ổn định), `feature/<tên>`, `fix/<tên>`.
- Commit theo Conventional Commits: `feat(music): add vote skip`, `fix(antiscam): handle punycode domain`.
- `.gitignore` phải có: `.env`, `data/`, `config/blocklist/`, `target/`, `*.db`, `logs/`.
- Không merge khi test fail.
