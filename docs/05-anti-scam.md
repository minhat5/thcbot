# 05 – Nghiệp vụ Anti-Scam / Anti-Spam

## 1. Mục tiêu & phạm vi

Phát hiện và xử lý **nhanh (< 1 giây)** các tin nhắn lừa đảo phổ biến trên Discord:

| Kiểu lừa đảo | Đặc điểm nhận dạng |
|---|---|
| Fake Nitro / Discord gift | Link domain nhái: `discorcl-gift.com`, `dlscord.gg`, `discord-nitro.ru`… + "free nitro" |
| Steam gift / "report nhầm" | Link nhái `steamcommunity`, nội dung "I accidentally reported you", "$50 gift" |
| Tài khoản bị hack | **Cùng 1 nội dung gửi vào nhiều kênh** trong vài giây, thường kèm `@everyone` + link/ảnh |
| Crypto/giveaway giả | "airdrop", "MrBeast giveaway", "withdraw", nhiều ảnh, link Telegram |
| Mời server 18+/scam | Invite link + "18+", "nudes", "onlyfans", "hot girls" |
| Link ẩn | Markdown `[discord.com](https://evil.xyz)` – chữ hiển thị khác domain thật |
| QR code đăng nhập | Ảnh QR + "scan to verify/claim" |

**Ngoài phạm vi**: kiểm duyệt nội dung chửi bới, NSFW chung (dùng Discord AutoMod).

> [!TIP]
> Bật thêm **Discord AutoMod** native (chặn keyword, mention spam) làm lớp phòng thủ đầu tiên. Bot là lớp thứ 2 cho các trường hợp AutoMod không làm được (cross-channel duplicate, domain blocklist cập nhật liên tục, lookalike domain).

## 2. Đối tượng được miễn trừ

Tin nhắn **bỏ qua hoàn toàn** nếu:

- Tác giả là bot hoặc webhook (trừ khi bật `scan-webhooks`).
- Tin nhắn trong DM.
- Tác giả có quyền `Administrator`, `Manage Messages` hoặc `Manage Guild`.
- Tác giả có role trong `whitelist-roles` hoặc kênh nằm trong `ignored-channels`.

> Domain trong `allowed-domains` (vd: `youtube.com`, `discord.com`, `github.com`) không bao giờ bị tính điểm link.

## 3. Chuẩn hóa dữ liệu đầu vào

`UrlExtractor` & tạo `MessageSnapshot`:

1. Lấy text từ `content` + tiêu đề/mô tả của embed + tên file đính kèm.
2. Chuẩn hóa text: lowercase, NFKC Unicode, bỏ ký tự zero-width (`\u200B-\u200D`, `\uFEFF`), thay homoglyph phổ biến (`0→o`, `1/l→i`, `rn→m`, Cyrillic `а,е,о,с` → Latin).
3. Trích URL: bắt cả URL không có scheme (`discord-gift.com/abc`), URL trong `<...>`, markdown link `[text](url)`.
4. Chuẩn hóa domain: lowercase, bỏ `www.`, decode punycode (`xn--`), lấy **registrable domain** (eTLD+1, dùng Public Suffix List – vd Guava `InternetDomainName`).
5. **Không** truy cập (fetch) URL của user để kiểm tra – tránh lộ IP bot & dính malware. (Tùy chọn: theo redirect của link rút gọn qua `HEAD` với timeout 2s, tắt mặc định.)

## 4. Các rule phát hiện & điểm

| Rule ID | Điều kiện | Điểm | hardBlock |
|---|---|---|---|
| `blocklist-domain` | Domain nằm trong danh sách phishing | 100 | ✅ |
| `lookalike-domain` | Domain cách `discord.com`, `discord.gift`, `discord.gg`, `discordapp.com`, `steamcommunity.com`, `steampowered.com` khoảng Levenshtein 1–3 (hoặc chứa từ khóa thương hiệu nhưng không phải domain chính chủ, vd `discord-nitro-free.com`) | 70 | |
| `masked-link` | Text hiển thị của markdown link là 1 domain khác domain thật | 50 | |
| `cross-channel-duplicate` | Cùng fingerprint nội dung xuất hiện ở **≥ 3 kênh** trong **60 giây** từ cùng user | 80 | |
| `rapid-duplicate` | Cùng fingerprint ≥ 4 lần trong 30 giây (cùng kênh) | 40 | |
| `mass-mention` | ≥ 5 mention user/role trong 1 tin, hoặc có `@everyone`/`@here` mà user không có quyền | 30 | |
| `scam-keyword` | Khớp cụm từ trong `scam-keywords` (vd "free nitro", "steam gift", "accidentally reported", "airdrop", "claim your") | 20 / cụm, tối đa 40 | |
| `invite-link` | Có invite `discord.gg/…`, `discord.com/invite/…` tới **server khác** | 25 | |
| `new-account` | Tài khoản tạo < 7 ngày **hoặc** vào server < 24 giờ | 15 (chỉ cộng khi đã có rule khác kích hoạt) | |
| `first-message-link` | Tin nhắn đầu tiên của user trong server có link | 15 | |
| `qr-image` | Có ảnh + keyword "scan", "qr", "verify" | 30 | |

- **Fingerprint** = SHA-256 của text đã chuẩn hóa (đã bỏ số, mention, khoảng trắng thừa) + danh sách domain. Tin chỉ có ảnh: fingerprint = tên file + kích thước.
- Lưu fingerprint trong Caffeine cache `Map<userId, Deque<(fingerprint, channelId, messageId, timestamp)>>`, TTL 2 phút, tối đa 20 phần tử/user. **Không lưu nội dung gốc**.

## 5. Tính điểm & phán quyết

```
totalScore = sum(signal.score)
if any(signal.hardBlock) -> totalScore = max(totalScore, 100)
```

| Mức | Điểm | Hành động |
|---|---|---|
| `CLEAN` | < 30 | Không làm gì |
| `SUSPICIOUS` | 30 – 59 | Chỉ log vào kênh mod (không xóa) |
| `LIKELY_SCAM` | 60 – 89 | Xóa tin + timeout **10 phút** + log mod |
| `SCAM` | ≥ 90 | Xóa tin + **purge** mọi tin của user trong 2 phút gần nhất (ở mọi kênh) + timeout **24 giờ** + DM cảnh báo + log mod kèm nút |

- Ngưỡng và thời lượng timeout cấu hình **theo từng guild**.
- Guild có thể bật `strict-mode` (giảm ngưỡng mỗi mức 15 điểm) khi đang bị tấn công.
- **Không tự động ban.** Ban chỉ do mod bấm nút. (Tùy chọn `auto-kick-on-scam` mặc định tắt.)

## 6. Hành động (`ActionExecutor`)

| # | Rule |
|---|---|
| S1 | Thứ tự: **xóa tin** → timeout → purge → DM → log. Xóa tin luôn làm đầu tiên để giảm thời gian tin lừa đảo hiển thị. |
| S2 | **Idempotent**: một user chỉ bị xử lý 1 lần trong 60 giây (lock theo `guildId:userId`). Khi spam 10 kênh, chỉ 1 lần timeout, 1 log; các tin còn lại chỉ bị xóa. |
| S3 | Purge dùng danh sách `messageId` trong fingerprint cache – không quét lịch sử kênh. |
| S4 | Kiểm tra quyền bot trước (`Manage Messages`, `Moderate Members`) và role bot phải cao hơn role user. Thiếu quyền → vẫn log cho mod kèm cảnh báo "bot thiếu quyền". |
| S5 | DM cho user (nếu mở DM): "Tài khoản của bạn có thể đã bị hack và gửi link lừa đảo trong **<server>**. Hãy đổi mật khẩu, bật 2FA và gỡ các ứng dụng lạ. Bạn đã bị timeout <thời gian>." Lỗi DM bỏ qua im lặng. |
| S6 | Tôn trọng rate-limit Discord: dùng `.queue()`, xóa hàng loạt cùng kênh bằng `purgeMessages`/bulk delete. |

## 7. Log cho Moderator (`ModLogPublisher`)

Embed gửi vào `mod-log-channel` của guild:

- Tiêu đề: mức phán quyết + màu (vàng SUSPICIOUS, cam LIKELY_SCAM, đỏ SCAM).
- User (mention + ID), tuổi tài khoản, thời gian vào server.
- Kênh, nội dung rút gọn ≤ 300 ký tự (link được làm vô hiệu: `hxxps://evil[.]com`).
- Danh sách rule kích hoạt + điểm từng rule, tổng điểm.
- Hành động đã thực hiện.
- Nút: **Bỏ timeout (false positive)** · **Ban** · **Đánh dấu domain an toàn** · **Thêm domain vào blocklist**.
  - Nút chỉ hoạt động với người có `Moderate Members`/`Ban Members`; mọi lần bấm được ghi lại (ai, lúc nào).
  - Nút **Ban** kiểm tra thứ bậc role (mod và bot đều phải có role cao hơn người bị ban, không cho tự ban / ban bot / ban chủ server), yêu cầu **xác nhận 2 bước** (ephemeral, hết hạn sau 60 giây), và tự khóa nút `Bỏ timeout` + `Ban` sau khi ban thành công.
  - Nếu server cấu hình `ban-notify-channel`, bot gửi thông báo công khai vào kênh đó sau khi ban.
  - "Bỏ timeout" tự thêm fingerprint vào danh sách bỏ qua 24 giờ để tránh xử lý lại.

## 8. Danh sách domain lừa đảo (`DomainBlocklist`)

- Nguồn: danh sách phishing domain công khai cho Discord (cấu hình URL trong `antiscam.blocklist-sources`) + blocklist riêng của từng guild (DB) + blocklist toàn cục do owner thêm.
- Refresh mỗi **6 giờ** trên thread nền; lưu bản sao vào `config/blocklist/` để khởi động không phụ thuộc mạng.
- Lưu trong `Set<String>` bất biến, thay thế nguyên tử (`AtomicReference`) khi refresh.
- Tải thất bại → giữ bản cũ, log `WARN`.
- `allowed-domains` luôn thắng blocklist.

## 9. Lệnh quản trị

| Lệnh | Mô tả | Quyền |
|---|---|---|
| `/antiscam status` | Bật/tắt, ngưỡng, kênh log, thống kê 24h | Manage Guild |
| `/antiscam toggle` | Bật/tắt module | Manage Guild |
| `/antiscam logchannel <channel>` | Đặt kênh log | Manage Guild |
| `/antiscam banchannel <channel>` | Đặt kênh gửi thông báo khi có thành viên bị ban | Manage Guild |
| `/antiscam strict <on/off>` | Chế độ nghiêm ngặt | Manage Guild |
| `/antiscam whitelist add/remove <role/channel>` | Miễn trừ | Manage Guild |
| `/antiscam domain allow/block/remove <domain>` | Quản lý domain riêng của guild | Manage Guild |
| `/antiscam test <text>` | Chạy rule lên đoạn text, trả điểm (ephemeral), không hành động | Manage Messages |

## 10. Hiệu năng & quyền riêng tư

- Toàn bộ pipeline rule chạy **trong bộ nhớ**, không I/O; mục tiêu p99 < 50ms. Rule chạy quá 20ms → log `WARN`.
- Cần privileged intent **`MESSAGE_CONTENT`** và **`GUILD_MEMBERS`** (bật trong Developer Portal; bot > 100 server phải xin verify).
- Không lưu nội dung tin nhắn vào DB. `moderation_log` chỉ lưu: guildId, userId, ruleIds, score, action, domain(s), nội dung rút gọn đã vô hiệu link, timestamp. Tự xóa log sau **30 ngày**.
- Tin nhắn **đã sửa** (`MessageUpdateEvent`) cũng phải được quét (kẻ gian hay gửi tin sạch rồi sửa thành link).

## 11. Bộ test bắt buộc

| Case | Kỳ vọng |
|---|---|
| `free nitro https://discorcl-gift.com/xyz @everyone` | SCAM |
| Cùng tin có link gửi vào 4 kênh trong 10 giây | SCAM, chỉ 1 lần timeout, cả 4 tin bị xóa |
| `[discord.com/gifts](https://dlscord.gg/a)` | ≥ LIKELY_SCAM |
| `xem video này https://youtube.com/watch?v=...` | CLEAN |
| Admin gửi link bất kỳ | Bỏ qua |
| `https://xn--dscord-...` (punycode nhái) | ≥ LIKELY_SCAM |
| Tin sạch, sau đó sửa thành link blocklist | SCAM |
| `discord.gg/abc` (invite server khác) từ tài khoản cũ | SUSPICIOUS hoặc thấp hơn (không xóa) |
