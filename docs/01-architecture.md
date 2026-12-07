# 01 – Kiến trúc & cấu trúc code

## 1. Cấu trúc thư mục

```
THCBot/
├── docs/                         # Tài liệu (thư mục này)
├── config/
│   ├── application.yml           # Cấu hình mặc định (commit được)
│   └── blocklist/                # File domain lừa đảo tải về (không commit)
├── data/                         # SQLite DB, log (không commit)
├── .env.example                  # Mẫu biến môi trường (commit được)
├── .env                          # Secret thật (KHÔNG commit)
├── pom.xml
└── src/
    ├── main/java/vn/thcbot/
    │   ├── App.java                      # Entry point: chỉ gọi Bootstrap
    │   ├── bootstrap/
    │   │   ├── Bootstrap.java            # Khởi tạo config, service, JDA theo thứ tự
    │   │   └── ServiceRegistry.java      # DI thủ công (tạo & giữ singleton)
    │   ├── config/
    │   │   ├── BotConfig.java            # Record bất biến, load từ yml + env
    │   │   ├── MusicConfig.java
    │   │   ├── AntiScamConfig.java
    │   │   └── GuildSettings.java        # Cấu hình riêng từng server (lưu DB)
    │   ├── listener/                     # Adapter JDA -> service (mỏng)
    │   │   ├── SlashCommandListener.java
    │   │   ├── ButtonListener.java
    │   │   ├── MessageListener.java      # Chuyển message cho AntiScamService
    │   │   └── VoiceStateListener.java   # Auto-leave khi kênh trống
    │   ├── command/
    │   │   ├── SlashCommand.java         # Interface chung
    │   │   ├── CommandContext.java       # Bọc SlashCommandInteractionEvent
    │   │   ├── CommandRegistry.java      # Đăng ký & dispatch
    │   │   ├── music/                    # PlayCommand, SkipCommand, QueueCommand...
    │   │   ├── moderation/               # ScamConfigCommand, WhitelistCommand...
    │   │   └── general/                  # PingCommand, HelpCommand
    │   ├── music/
    │   │   ├── MusicService.java         # API nghiệp vụ duy nhất cho command gọi
    │   │   ├── GuildMusicManager.java    # 1 instance / guild: player + scheduler
    │   │   ├── TrackScheduler.java       # Hàng đợi, loop, chuyển bài
    │   │   ├── AudioSendHandler.java     # Cầu nối lavaplayer -> JDA
    │   │   ├── model/                    # TrackRequest, LoopMode, QueueSnapshot
    │   │   └── source/
    │   │       ├── AudioSourceFactory.java   # Cấu hình AudioPlayerManager + youtube-source
    │   │       ├── TrackLoader.java          # Load có cache, dedupe, rate-limit
    │   │       ├── SearchCache.java
    │   │       └── SourceHealthMonitor.java  # Circuit breaker cho YouTube
    │   ├── antiscam/
    │   │   ├── AntiScamService.java      # Điều phối: chạy rule -> tính điểm -> hành động
    │   │   ├── model/                    # MessageSnapshot, Verdict, Signal, Severity
    │   │   ├── rule/
    │   │   │   ├── DetectionRule.java    # Interface
    │   │   │   ├── BlocklistDomainRule.java
    │   │   │   ├── LookalikeDomainRule.java
    │   │   │   ├── CrossChannelDuplicateRule.java
    │   │   │   ├── MassMentionRule.java
    │   │   │   ├── ScamKeywordRule.java
    │   │   │   ├── MaskedLinkRule.java
    │   │   │   ├── InviteLinkRule.java
    │   │   │   └── NewAccountRule.java
    │   │   ├── action/
    │   │   │   ├── ActionExecutor.java   # Xóa, timeout, DM, purge
    │   │   │   └── ModLogPublisher.java  # Gửi embed + nút cho mod
    │   │   └── domain/
    │   │       ├── DomainBlocklist.java  # Tải & refresh danh sách phishing
    │   │       └── UrlExtractor.java     # Tách & chuẩn hóa URL
    │   ├── persistence/
    │   │   ├── Database.java             # HikariCP + migration
    │   │   ├── GuildSettingsRepository.java
    │   │   └── ModerationLogRepository.java
    │   └── common/
    │       ├── EmbedFactory.java         # Mọi embed tạo tại đây (thống nhất UI)
    │       ├── Messages.java             # Chuỗi hiển thị (i18n vi/en)
    │       ├── RateLimiter.java          # Token bucket dùng chung
    │       └── TimeFormat.java
    ├── main/resources/
    │   ├── logback.xml
    │   ├── messages_vi.properties
    │   └── db/migration/V1__init.sql
    └── test/java/vn/thcbot/              # Mirror cấu trúc main
```

## 2. Phân lớp & quy tắc phụ thuộc

```mermaid
flowchart TD
    JDA["JDA Gateway Events"] --> L["listener/"]
    L --> C["command/"]
    L --> AS["antiscam/AntiScamService"]
    C --> MS["music/MusicService"]
    C --> AS
    MS --> SRC["music/source/"]
    AS --> R["antiscam/rule/"]
    AS --> ACT["antiscam/action/"]
    MS --> P["persistence/"]
    AS --> P
    C --> CM["common/"]
    MS --> CM
    AS --> CM
```

**Quy tắc bắt buộc:**

| # | Rule |
|---|---|
| A1 | `listener` chỉ được gọi `command.CommandRegistry` hoặc `*Service`. Không có `if/else` nghiệp vụ trong listener. |
| A2 | `command` chỉ: validate input, kiểm tra quyền, gọi service, trả lời user. Không thao tác trực tiếp `AudioPlayer` hay `TrackScheduler`. |
| A3 | `music` và `antiscam` **không phụ thuộc lẫn nhau**. |
| A4 | `antiscam.rule.*` là **hàm thuần**: nhận `MessageSnapshot`, trả `Optional<Signal>`. Không gọi Discord API, không ghi DB → dễ unit test. |
| A5 | Chỉ `antiscam.action.*` mới được xóa tin nhắn/timeout/ban. |
| A6 | Chỉ `persistence` được viết SQL. |
| A7 | `common` không phụ thuộc vào package nào khác của dự án. |
| A8 | Không dùng static mutable state. Mọi singleton tạo trong `ServiceRegistry` và truyền qua constructor. |

## 3. Interface cốt lõi

### 3.1. SlashCommand

```java
public interface SlashCommand {
    SlashCommandData definition();          // tên, mô tả, option
    void execute(CommandContext ctx);       // không throw checked exception
    default Duration cooldown() { return Duration.ofSeconds(3); }
    default boolean guildOnly() { return true; }
}
```

- Mỗi lệnh là **1 class**, đặt tên `<Tên>Command` (`PlayCommand`).
- Đăng ký trong `CommandRegistry` tại bootstrap; không dùng reflection scan.

### 3.2. DetectionRule

```java
public interface DetectionRule {
    String id();                                     // "blocklist-domain"
    Optional<Signal> evaluate(MessageSnapshot msg, GuildSettings settings);
}

public record Signal(String ruleId, int score, String reason, boolean hardBlock) {}
```

- `MessageSnapshot` là record bất biến được tạo từ `Message` của JDA (content, authorId, accountCreatedAt, memberJoinedAt, channelId, roleIds, urls, mentionCount, attachments…). Rule **không** nhận object JDA.

## 4. Luồng xử lý chính

### 4.1. Lệnh `/play`

```mermaid
sequenceDiagram
    participant U as User
    participant L as SlashCommandListener
    participant C as PlayCommand
    participant M as MusicService
    participant T as TrackLoader
    participant S as TrackScheduler
    U->>L: /play query
    L->>C: dispatch (sau khi check cooldown)
    C->>C: deferReply() ngay lập tức
    C->>C: validate: user trong voice? cùng kênh với bot?
    C->>M: play(guild, member, query)
    M->>T: load(query) (cache -> rate limit -> youtube-source)
    T-->>M: AudioTrack / Playlist / lỗi
    M->>S: enqueue(TrackRequest)
    M-->>C: PlayResult
    C-->>U: editOriginal(embed)
```

### 4.2. Tin nhắn mới (anti-scam)

```mermaid
sequenceDiagram
    participant L as MessageListener
    participant A as AntiScamService
    participant R as Rules
    participant X as ActionExecutor
    participant G as ModLogPublisher
    L->>A: onMessage(snapshot)
    A->>A: bỏ qua nếu bot / miễn trừ / DM
    A->>R: chạy tất cả rule
    R-->>A: List<Signal>
    A->>A: tổng điểm -> Verdict
    A->>X: thực thi hành động theo Verdict
    A->>G: gửi log cho mod (nếu >= ngưỡng log)
```

## 5. Bootstrap order

1. Load `BotConfig` (fail-fast nếu thiếu `DISCORD_TOKEN`).
2. Khởi tạo `Database` + chạy migration.
3. Khởi tạo `AudioSourceFactory` → `AudioPlayerManager`.
4. Khởi tạo service: `MusicService`, `DomainBlocklist` (load file cache local trước, refresh nền sau), `AntiScamService`.
5. Đăng ký command vào `CommandRegistry`.
6. Build JDA với listener, `awaitReady()`.
7. Sync slash command (guild-scope khi dev, global khi prod).
8. Đăng ký shutdown hook: dừng player, đóng DB, `jda.shutdown()`.
