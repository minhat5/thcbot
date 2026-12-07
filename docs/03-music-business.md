# 03 – Nghiệp vụ Music

## 1. Danh sách lệnh

| Lệnh | Tham số | Mô tả | Quyền |
|---|---|---|---|
| `/play` | `query` (URL bài, URL playlist hoặc từ khóa), `shuffle` (bool, tùy chọn), `next` (bool, tùy chọn – chèn lên đầu hàng đợi, chỉ DJ) | Phát/thêm vào hàng đợi. Từ khóa → search YouTube, lấy kết quả đầu. Link playlist → thêm cả danh sách (xem §4) | Mọi người |
| `/search` | `query` | Hiện 5 kết quả + select menu để chọn | Mọi người |
| `/pause` · `/resume` | – | Tạm dừng / tiếp tục | Mọi người trong kênh |
| `/skip` | – | Bỏ qua bài hiện tại (xem rule vote skip) | Xem §5 |
| `/stop` | – | Dừng, xóa hàng đợi, rời kênh | DJ |
| `/queue` | `page` | Xem hàng đợi (10 bài/trang, nút ◀ ▶) | Mọi người |
| `/nowplaying` | – | Bài đang phát + thanh tiến trình | Mọi người |
| `/remove` | `position`, `scope` (`track` \| `playlist`, mặc định `track`) | Xóa 1 bài, hoặc xóa **toàn bộ các bài cùng playlist** với bài ở vị trí đó | Người thêm bài/playlist hoặc DJ |
| `/move` | `from`, `to` | Đổi vị trí bài | DJ |
| `/shuffle` | – | Trộn hàng đợi | DJ |
| `/loop` | `off` \| `track` \| `queue` | Chế độ lặp | DJ |
| `/volume` | `0–150` | Âm lượng | DJ |
| `/seek` | `mm:ss` | Tua (không áp dụng cho livestream) | DJ |
| `/leave` | – | Rời kênh | DJ |

**DJ** = có role DJ (cấu hình theo guild) **hoặc** quyền `Manage Channels` **hoặc** là người duy nhất đang nghe cùng bot.

## 2. Điều kiện tiên quyết (kiểm tra theo thứ tự)

1. Lệnh dùng trong guild (không phải DM).
2. User đang ở voice channel.
3. Nếu bot đã ở voice channel khác trong cùng guild → từ chối: "Bot đang phát ở kênh **X**".
4. Bot có quyền `Connect` + `Speak` tại kênh đó; nếu kênh full mà bot không có `Move Members` → từ chối.
5. Cooldown user chưa hết → từ chối ephemeral.

## 3. Hàng đợi (Queue)

| Rule | Giá trị mặc định (config) |
|---|---|
| Số bài tối đa trong hàng đợi / guild | 200 |
| Số bài lẻ tối đa một user có trong hàng đợi | 25 |
| Số bài tối đa khi import 1 playlist | 100 (cắt bớt và báo user) |
| Số playlist một user có trong hàng đợi cùng lúc | 2 |
| Cooldown import playlist / user | 30 giây |
| Thời lượng tối đa 1 bài | 3 giờ |
| Cho phép livestream | Có (không seek, không tính vào giới hạn thời lượng) |
| Chống trùng | Không cho thêm bài đã có trong 10 bài kế tiếp |

- Mỗi phần tử là `TrackRequest(AudioTrack track, long requesterId, Instant requestedAt, Optional<PlaylistBatch> batch)`.
  - `PlaylistBatch(String batchId, String playlistName, String sourceUrl, int totalTracks)` – các bài cùng một lần import playlist dùng chung 1 `batchId` (UUID) để hiển thị và xóa theo nhóm.
- Khi bài kết thúc (`onTrackEnd` với `mayStartNext=true`):
  - `LoopMode.TRACK` → phát lại bản `makeClone()`.
  - `LoopMode.QUEUE` → đẩy bản clone xuống cuối hàng đợi rồi phát bài tiếp.
  - `LoopMode.OFF` → phát bài tiếp; hết bài → trạng thái `IDLE`.
- Track lỗi (`onTrackException`): log, báo kênh text "Không phát được **X**, chuyển bài tiếp", tự skip. Nếu **3 bài lỗi liên tiếp** → dừng và báo nguồn có thể đang bị chặn (xem file 04).

## 4. Phát từ link & danh sách phát (Playlist)

### 4.1. Phân loại input của `/play`

`TrackLoader` phân loại `query` **trước khi** gọi lavaplayer:

| Input | Ví dụ | Xử lý |
|---|---|---|
| Link video | `youtube.com/watch?v=ID`, `youtu.be/ID`, `youtube.com/shorts/ID`, `music.youtube.com/watch?v=ID` | Chuẩn hóa → `https://www.youtube.com/watch?v=ID`, load 1 bài |
| Link video có thời điểm | `...?v=ID&t=90` hoặc `t=1m30s` | **Bỏ qua tham số `t`**, load 1 bài và luôn phát **từ đầu** (muốn tua thì dùng `/seek`) |
| Link playlist | `youtube.com/playlist?list=PL...`, `music.youtube.com/playlist?list=OLAK5uy_...` (album) | Load cả playlist (§4.2) |
| Link video **nằm trong** playlist | `watch?v=ID&list=PL...` | Phát **1 bài** `ID` + hiện nút **"➕ Thêm cả playlist"** (§4.3) |
| Mix / Radio tự động | `list=RD...`, `list=RDMM...`, `start_radio=1` | **Không** load cả mix (danh sách vô hạn, tốn request). Chỉ phát bài `v=ID`, báo "Mix tự động không hỗ trợ" |
| Playlist hệ thống | `list=LL` (Liked), `list=WL` (Watch later) | Từ chối: playlist riêng tư, bot không truy cập được |
| Nguồn khác | SoundCloud (track/set), Bandcamp (track/album) | Cho phép nếu bật trong config `music.allowed-sources`; playlist áp dụng cùng rule §4.2 |
| Link HTTP khác | `http://.../file.mp3` | Mặc định **tắt** (`allow-http-source: false`). Nếu bật: chặn IP nội bộ/localhost (`10.*`, `192.168.*`, `127.*`, `169.254.*`…) |
| Không phải URL | `sơn tùng chúng ta của hiện tại` | Search `ytsearch:` (có cache), lấy kết quả đầu |

### 4.2. Import playlist

1. `deferReply()` ngay (playlist có thể load 2–5 giây).
2. Kiểm tra điều kiện: user chưa vượt **2 playlist** đang trong hàng đợi, hết cooldown 30 giây, hàng đợi còn chỗ.
3. Load playlist **một lần** qua lavaplayer (chỉ lấy metadata, **không** resolve stream của từng bài).
4. Lọc danh sách theo thứ tự:
   - Bỏ bài không khả dụng (riêng tư, đã xóa, chặn vùng).
   - Bỏ bài vượt `max-track-duration`.
   - Bỏ bài trùng ID trong cùng playlist.
   - Nếu `shuffle=true` → trộn danh sách đã lọc.
5. Cắt theo `min(max-playlist-size, chỗ trống còn lại của hàng đợi guild)`.
6. Gắn chung 1 `PlaylistBatch` cho tất cả bài, thêm vào hàng đợi (cuối hàng, hoặc đầu hàng nếu `next=true`) bằng **1 thao tác atomic** – không để lệnh khác chen vào giữa.
7. Nếu player đang rảnh → phát bài đầu tiên.
8. Trả embed tổng kết.

> Bài trong playlist **không** tính vào giới hạn 25 bài lẻ/user, nhưng vẫn tính vào giới hạn 200 bài/guild.

**Embed tổng kết:**

```
📃 Đã thêm playlist: Nhạc Chill 2026
✅ Thêm: 87 bài · ⏱ Tổng: 5:42:10
⚠️ Bỏ qua: 9 không khả dụng · 2 quá dài · 2 vượt giới hạn hàng đợi
▶️ Bài đầu: Ngày Mai Người Ta Lấy Chồng — Thành Đạt
👤 Người thêm: @user
```

**Các lỗi cần xử lý:**

| Tình huống | Phản hồi (ephemeral) |
|---|---|
| Playlist riêng tư / không tồn tại | "Không tìm thấy playlist hoặc playlist đang ở chế độ riêng tư." |
| Playlist rỗng sau khi lọc | "Playlist không có bài nào phát được." |
| Hàng đợi đã đầy | "Hàng đợi đã đầy (200/200 bài)." |
| Đã có 2 playlist trong hàng đợi | "Bạn đã có 2 playlist đang chờ, hãy đợi phát xong hoặc dùng `/remove scope:playlist`." |
| YouTube đang bị chặn (circuit breaker mở) | "YouTube tạm thời không khả dụng, vui lòng thử lại sau." – **không** fallback playlist sang nguồn khác |

### 4.3. Link video nằm trong playlist (`v=` + `list=`)

- Phát bài `v=ID` ngay (không load playlist → không tốn request).
- Kèm nút **"➕ Thêm cả playlist"**, hiệu lực **60 giây**, chỉ người gọi lệnh bấm được.
- Bấm nút → chạy luồng §4.2, **bỏ qua** bài `ID` đã thêm để không trùng.
- Hết 60 giây → gỡ nút (edit message).

### 4.4. Hiển thị playlist trong hàng đợi

- `/queue`: các bài thuộc playlist hiển thị kèm tag, vd `12. Tên bài [📃 Nhạc Chill 2026]`.
- `/nowplaying`: nếu bài thuộc playlist → hiện "Bài 5/87 trong *Nhạc Chill 2026*".
- `/remove position:12 scope:playlist` → xóa tất cả bài **chưa phát** cùng `batchId` với bài số 12; nếu bài đang phát thuộc playlist đó thì không bị dừng.
- `LoopMode.QUEUE` lặp lại toàn bộ hàng đợi, bao gồm cả playlist.

## 5. Skip & Vote skip

- Người thêm bài hoặc DJ: skip ngay.
- Người khác: tạo vote. Skip khi số vote ≥ **50%** số người (không tính bot) đang ở voice channel, làm tròn lên.
- Vote reset khi chuyển bài. Người rời kênh thì vote của họ bị bỏ.

## 6. Trạng thái player

```mermaid
stateDiagram-v2
    [*] --> Disconnected
    Disconnected --> Playing: /play (join + phát)
    Playing --> Paused: /pause
    Paused --> Playing: /resume
    Playing --> Idle: hết hàng đợi
    Idle --> Playing: /play
    Idle --> Disconnected: idle quá 3 phút
    Playing --> Disconnected: /stop, /leave, kênh trống quá 1 phút
    Paused --> Disconnected: paused quá 10 phút
```

- **Auto-leave**:
  - Hàng đợi trống quá `idle-timeout` (3 phút) → rời kênh.
  - Không còn người (trừ bot) trong kênh quá `empty-timeout` (1 phút) → tạm dừng ngay, rời kênh sau timeout.
  - Pause quá 10 phút → rời kênh.
- Khi bot bị kick khỏi voice / kênh bị xóa → hủy `GuildMusicManager`, giải phóng player (`player.destroy()`).

## 7. Hiển thị

- Embed "Now Playing": tiêu đề (link), kênh/tác giả, thời lượng, người yêu cầu, thumbnail, vị trí trong hàng đợi.
- Lệnh lỗi trả **ephemeral**; thông báo thành công công khai.
- Không spam kênh: chỉ gửi "Now Playing" khi đổi bài và xóa (hoặc edit) tin "Now Playing" cũ.

## 8. Persist (tùy chọn)

- Lưu `GuildSettings` vào DB: `djRoleId`, `defaultVolume`, `musicChannelId` (giới hạn kênh text được dùng lệnh nhạc).
- Không persist hàng đợi qua lần restart (tránh resolve lại hàng loạt URL → tăng nguy cơ bị chặn).
