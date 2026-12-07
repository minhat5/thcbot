# 04 – Phát nhạc YouTube & hạn chế bị chặn

> [!WARNING]
> Phát/stream nội dung YouTube qua bot là trái với Điều khoản dịch vụ của YouTube. Không có cách nào đảm bảo 100% không bị chặn – YouTube liên tục thay đổi cơ chế. Mục tiêu của tài liệu này là **giảm tối đa** lỗi bằng cách dùng đúng thư viện, gửi ít request và xử lý lỗi êm. Nên dùng cho server nhỏ/riêng tư, không thương mại hóa.

## 1. Vì sao bot bị YouTube chặn

| Nguyên nhân | Biểu hiện |
|---|---|
| Dùng thư viện cũ (YouTube source mặc định của lavaplayer, ytdl cũ) | `This video is unavailable`, lỗi cipher/signature, 403 khi stream |
| IP datacenter (VPS, cloud) bị gắn cờ | `Sign in to confirm you're not a bot`, `LOGIN_REQUIRED` |
| Gửi quá nhiều request (search liên tục, resolve cả playlist) | HTTP 429, sau đó bị chặn cả IP vài giờ |
| Client API bị YouTube khóa/đổi | Một số video hoặc toàn bộ video lỗi đột ngột sau khi YouTube cập nhật |

## 2. Rule chọn công nghệ

| # | Rule |
|---|---|
| Y1 | Dùng **`dev.lavalink.youtube:common`** (youtube-source) cho YouTube. Khi đăng ký source của lavaplayer **phải loại YouTube source cũ** ra. |
| Y2 | **Không** dùng `yt-dlp` tải file về disk cho mỗi request (chậm, tốn tài nguyên, dễ bị rate-limit). |
| Y3 | Danh sách **client** của youtube-source (ví dụ `MUSIC`, `WEB`, `WEBEMBEDDED`, `TVHTML5EMBEDDED`, `TV`, `ANDROID_VR`…) phải đọc từ **config**, không hard-code, để đổi được ngay khi một client chết mà không cần build lại. Tên client hợp lệ: xem README của youtube-source tại thời điểm code. |
| Y4 | Pin version trong `pom.xml`, nhưng **kiểm tra release mới của youtube-source mỗi tuần** (hoặc dùng Renovate/Dependabot). Đây là nguyên nhân số 1 khiến nhạc ngừng hoạt động. |
| Y5 | Khi cần scale nhiều server/nhiều bot: tách audio sang **Lavalink node** (cùng plugin youtube-source), bot chỉ làm client. |

### Mẫu cấu hình (minh họa)

```java
public final class AudioSourceFactory {
    public AudioPlayerManager create(MusicConfig cfg) {
        AudioPlayerManager pm = new DefaultAudioPlayerManager();

        // 1. YouTube qua youtube-source, client đọc từ config
        Client[] clients = cfg.youtubeClients().stream()
                .map(YoutubeClientResolver::fromName)   // "MUSIC" -> new Music(), ...
                .toArray(Client[]::new);
        YoutubeAudioSourceManager yt = new YoutubeAudioSourceManager(true, clients);

        // 2. OAuth (tùy chọn) – chỉ bật khi đã cấu hình refresh token
        cfg.youtubeOAuthRefreshToken().ifPresent(token -> yt.useOauth2(token, true));

        pm.registerSourceManager(yt);

        // 3. Các source khác, LOẠI YouTube source cũ của lavaplayer
        AudioSourceManagers.registerRemoteSources(pm,
                com.sedmelluq.discord.lavaplayer.source.youtube.YoutubeAudioSourceManager.class);

        pm.getConfiguration().setFilterHotSwapEnabled(true);
        return pm;
    }
}
```

> [!NOTE]
> Tên class/method trên theo API youtube-source tại thời điểm viết; đối chiếu lại README của phiên bản bạn dùng.

## 3. Xác thực (giảm lỗi "Sign in to confirm you're not a bot")

| # | Rule |
|---|---|
| Y6 | OAuth / cookie chỉ dùng **tài khoản Google phụ**, **không bao giờ** dùng tài khoản chính – tài khoản có thể bị khóa. |
| Y7 | Refresh token / cookie / poToken lưu trong `.env` hoặc secret manager; không log, không commit. |
| Y8 | Nếu dùng `poToken` + `visitorData`: lấy qua công cụ được youtube-source khuyến nghị, cho phép cập nhật qua config/lệnh admin mà không restart. |
| Y9 | Mặc định **tắt** OAuth; chỉ bật khi đã gặp lỗi LOGIN_REQUIRED. Ghi log `WARN` khi OAuth refresh thất bại. |

## 4. Giảm số request gửi tới YouTube

Đây là phần quan trọng nhất về mặt nghiệp vụ, toàn bộ nằm trong `TrackLoader`.

| # | Rule | Mặc định |
|---|---|---|
| Y10 | **Cache kết quả search**: key = query đã chuẩn hóa (lowercase, trim, gộp khoảng trắng), value = danh sách video ID + metadata. | TTL 6 giờ, tối đa 5.000 entry |
| Y11 | **Cache metadata theo video ID** (title, duration, author, thumbnail) để `/queue`, `/search` không gọi lại. | TTL 24 giờ |
| Y12 | **Không cache stream URL** (hết hạn nhanh, gắn với IP). Chỉ resolve stream khi bài **bắt đầu phát**. | – |
| Y13 | **Gộp request trùng**: nếu 2 lệnh cùng load một query/URL đồng thời, chỉ gửi 1 request (map `query -> CompletableFuture`). | – |
| Y14 | **Rate limit toàn cục** cho request YouTube (token bucket). | 3 request/giây, burst 5 |
| Y15 | **Rate limit theo user** cho `/play`, `/search`. | 1 lệnh / 3 giây |
| Y16 | **Playlist**: chỉ lấy metadata (một lần load playlist), cắt ở `max-playlist-size`; không resolve trước stream của từng bài. Giới hạn số trang youtube-source tải (`playlist-page-count`) tương ứng với `max-playlist-size`. Không load Mix/Radio (`list=RD...`). Chi tiết: [03-music-business.md §4](03-music-business.md). | 100 bài |
| Y16b | **Cache playlist** theo `list` ID (danh sách video ID + metadata + tên playlist) để nhiều người cùng thêm 1 playlist không gọi lại YouTube. | TTL 1 giờ, tối đa 200 entry |
| Y16c | Import playlist có **cooldown riêng** / user và giới hạn 2 playlist / user trong hàng đợi. | 30 giây |
| Y17 | Không có tính năng "autoplay/related" chạy nền liên tục. Nếu có, giới hạn 1 request/bài và chỉ khi hàng đợi trống. | Tắt |
| Y18 | Không pre-load bài tiếp theo sớm hơn 10 giây trước khi bài hiện tại kết thúc. | – |

## 5. Xử lý khi bị chặn – Circuit breaker

`SourceHealthMonitor` theo dõi kết quả của mọi lần load/phát YouTube.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Open: >= 5 lỗi chặn trong 2 phút
    Open --> HalfOpen: sau thời gian chờ (backoff)
    HalfOpen --> Closed: 1 request thử thành công
    HalfOpen --> Open: request thử thất bại (tăng backoff x2)
```

- **Lỗi được tính là "bị chặn"**: HTTP 429, 403 khi stream, thông điệp chứa `Sign in to confirm`, `LOGIN_REQUIRED`, `not a bot`. Lỗi kiểu "video riêng tư/bị xóa/giới hạn vùng" **không** tính.
- **Closed**: hoạt động bình thường.
- **Open**: không gửi request YouTube. Backoff khởi đầu 5 phút, nhân đôi mỗi lần thất bại, tối đa 2 giờ.
  - `/play <từ khóa>` → fallback search sang nguồn khác nếu bật (`scsearch:` SoundCloud), và ghi rõ trong embed "Nguồn: SoundCloud (YouTube tạm thời không khả dụng)".
  - `/play <link YouTube>` → báo user thân thiện, không retry.
  - Gửi cảnh báo 1 lần vào kênh log của owner bot.
- **HalfOpen**: cho phép đúng 1 request thử.
- Retry trong một request: tối đa **1 lần** với client khác (youtube-source tự thử theo thứ tự client), **không** retry vòng lặp.

## 6. Hạ tầng

| # | Rule |
|---|---|
| Y19 | Biết rằng IP datacenter dễ bị gắn cờ hơn IP dân dụng. Nếu chạy trên VPS và lỗi kéo dài, ưu tiên: cập nhật youtube-source → đổi thứ tự client → bật OAuth/poToken. |
| Y20 | Chạy **1 instance** cho mỗi IP; không chạy nhiều bot cùng IP chia nhau gọi YouTube. |
| Y21 | Đặt `User-Agent`/header để thư viện tự quản lý; không tự chế request HTTP tới YouTube ngoài thư viện. |

## 7. Giám sát

Metric/log cần có (log `INFO` định kỳ 15 phút hoặc expose qua lệnh `/admin health`):

- Số load thành công / thất bại theo loại lỗi.
- Trạng thái circuit breaker hiện tại.
- Tỉ lệ cache hit search.
- Phiên bản youtube-source đang chạy.

## 8. Checklist khi nhạc đột ngột không phát được

1. Xem log: lỗi thuộc loại nào (cipher, 403, LOGIN_REQUIRED, 429)?
2. Kiểm tra issue/release mới của youtube-source → cập nhật dependency.
3. Thử đổi thứ tự `youtube.clients` trong config.
4. Nếu LOGIN_REQUIRED: bật OAuth với tài khoản phụ hoặc cập nhật poToken.
5. Nếu 429: chờ hết backoff, giảm `global-rate-limit`, kiểm tra có vòng lặp gọi YouTube không.
