# 06 – Cấu hình, bảo mật & triển khai

## 1. Biến môi trường (`.env`)

```dotenv
# Bắt buộc
DISCORD_TOKEN=
OWNER_ID=                    # Discord user ID của chủ bot
# Dev: sync lệnh vào 1 guild cho nhanh; để trống khi prod (global)
DEV_GUILD_ID=

# YouTube (tùy chọn, xem docs/04)
YOUTUBE_OAUTH_REFRESH_TOKEN=
YOUTUBE_PO_TOKEN=
YOUTUBE_VISITOR_DATA=

DATABASE_PATH=data/thcbot.db
LOG_LEVEL=INFO
```

- Commit `.env.example` (giá trị rỗng), **không** commit `.env`.
- `BotConfig` fail-fast khi thiếu `DISCORD_TOKEN`; in ra key bị thiếu, **không** in giá trị.

## 2. `config/application.yml`

```yaml
music:
  max-queue-size: 200
  max-user-tracks: 25
  max-playlist-size: 100
  max-user-playlists: 2           # số playlist 1 user có trong hàng đợi cùng lúc
  playlist-cooldown: 30s
  playlist-cache-ttl: 1h
  add-playlist-button-timeout: 60s
  allow-mix-playlist: false       # list=RD... (Mix/Radio tự động)
  allowed-sources: [youtube, soundcloud, bandcamp]
  allow-http-source: false        # link file nhạc trực tiếp
  max-track-duration: 3h
  allow-livestream: true
  default-volume: 60
  idle-timeout: 3m
  empty-channel-timeout: 1m
  paused-timeout: 10m
  vote-skip-ratio: 0.5
  command-cooldown: 3s
  youtube:
    clients: [MUSIC, TVHTML5EMBEDDED, WEB, ANDROID_VR]   # kiểm tra README youtube-source
    oauth-enabled: false
    search-cache-ttl: 6h
    search-cache-size: 5000
    metadata-cache-ttl: 24h
    global-rate-limit-per-sec: 3
    global-rate-limit-burst: 5
    circuit-breaker:
      failure-threshold: 5
      window: 2m
      initial-backoff: 5m
      max-backoff: 2h
    fallback-search: scsearch   # để trống để tắt fallback

antiscam:
  enabled-by-default: true
  thresholds: { suspicious: 30, likely-scam: 60, scam: 90 }
  strict-mode-offset: 15
  timeout-likely-scam: 10m
  timeout-scam: 24h
  purge-window: 2m
  duplicate:
    cross-channel-count: 3
    cross-channel-window: 60s
    same-channel-count: 4
    same-channel-window: 30s
  new-account-age: 7d
  new-member-age: 24h
  mass-mention-threshold: 5
  blocklist-refresh: 6h
  blocklist-sources: []          # URL danh sách phishing domain công khai
  allowed-domains: [discord.com, discord.gg, discordapp.com, youtube.com, youtu.be, github.com, tenor.com, steampowered.com, steamcommunity.com]
  protected-brands: [discord, steam, nitro]
  scam-keywords: ["free nitro", "nitro for free", "steam gift", "accidentally reported", "airdrop", "claim your", "gift for you", "18+ leaks"]
  log-retention: 30d
```

## 3. Discord Developer Portal

- **Privileged intents**: `MESSAGE_CONTENT`, `SERVER MEMBERS`.
- `GatewayIntent` trong JDA: `GUILD_MESSAGES`, `MESSAGE_CONTENT`, `GUILD_MEMBERS`, `GUILD_VOICE_STATES`, `DIRECT_MESSAGES` (tùy chọn).
- Cache: `CacheFlag.VOICE_STATE` bật; `MemberCachePolicy.VOICE.or(MemberCachePolicy.OWNER)` để tiết kiệm RAM.
- Quyền mời bot (OAuth2 URL): `View Channels`, `Send Messages`, `Embed Links`, `Read Message History`, `Manage Messages`, `Moderate Members`, `Connect`, `Speak`, `Use Slash Commands`. Thêm `Ban Members` chỉ khi dùng nút Ban.
- Role của bot phải đặt **trên** role của thành viên thường để timeout được.

> [!IMPORTANT]
> Discord đã chuyển voice sang mã hóa đầu-cuối (giao thức **DAVE**). Kiểm tra phiên bản JDA bạn dùng đã hỗ trợ DAVE (có thể cần thêm module/thư viện đi kèm theo hướng dẫn của JDA), nếu không bot sẽ không vào/phát được voice.

## 4. Triển khai miễn phí (Oracle Cloud Always Free 1 OCPU / 4 GB RAM ARM64)

- Chạy bằng `docker compose up -d --build` (hỗ trợ cả `amd64` và `arm64`, mount `data/`, `config/`, `logs/` ra ngoài container).
- Stack Docker gồm 3 container nội bộ (chi phí 0đ, không mở port ra internet):
  - `thcbot`: chạy với `-Xms1024m -Xmx1536m -XX:+AlwaysPreTouch` để giữ RAM sử dụng ổn định > 20% trên máy 4 GB (tránh quy tắc thu hồi idle của Oracle). Nên đặt thêm Budget Alert 1 USD trên Oracle Cloud Console.
  - `yt-cipher`: giải mã chữ ký `base.js` từ xa khi YouTube đổi player script.
  - `pot-provider`: tự động cấp mới `poToken` + `visitorData` cho client `WEB` (bot tự gọi làm mới mỗi 4 giờ).
- Graceful shutdown: shutdown hook dừng tất cả player, đóng DB, `jda.shutdown()` + `awaitShutdown(10s)`.
- Mỗi IP chỉ chạy 1 instance bot (xem docs/04 – Y20). Nếu chạy máy ở nhà (IP dân dụng), không cần mở port modem.

## 5. Giám sát & vận hành

| Hạng mục | Cách làm |
|---|---|
| Health | Lệnh `/admin health` (chỉ `OWNER_ID`): ping gateway, số guild, số player đang phát, trạng thái circuit breaker YouTube, số tin bị xử lý anti-scam 24h, phiên bản thư viện |
| Log | File xoay vòng theo ngày (`logs/thcbot.%d.log`), giữ 14 ngày |
| Cảnh báo | Gửi DM/kênh log owner khi: circuit breaker mở, tải blocklist lỗi 3 lần liên tiếp, bot mất kết nối > 5 phút |
| Cập nhật | Kiểm tra release JDA, lavaplayer, youtube-source hàng tuần |

## 6. Checklist bảo mật

- [ ] `.env`, `data/`, `config/blocklist/` có trong `.gitignore`.
- [ ] Token bị lộ → reset ngay trên Developer Portal.
- [ ] Không log token/cookie/OAuth; không log toàn văn tin nhắn user.
- [ ] Lệnh admin kiểm tra quyền ở **server-side** (không chỉ dựa vào `setDefaultPermissions`).
- [ ] Nút trên embed mod-log kiểm tra lại quyền người bấm.
- [ ] Không eval/exec input của user; không fetch URL user gửi (trừ tính năng mở rộng redirect đã tắt mặc định).
