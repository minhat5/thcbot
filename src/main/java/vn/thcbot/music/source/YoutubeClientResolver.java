package vn.thcbot.music.source;

import dev.lavalink.youtube.clients.AndroidMusicWithThumbnail;
import dev.lavalink.youtube.clients.AndroidVrWithThumbnail;
import dev.lavalink.youtube.clients.AndroidWithThumbnail;
import dev.lavalink.youtube.clients.IosWithThumbnail;
import dev.lavalink.youtube.clients.MWebWithThumbnail;
import dev.lavalink.youtube.clients.MusicWithThumbnail;
import dev.lavalink.youtube.clients.Tv;
import dev.lavalink.youtube.clients.TvHtml5SimplyWithThumbnail;
import dev.lavalink.youtube.clients.WebEmbeddedWithThumbnail;
import dev.lavalink.youtube.clients.WebWithThumbnail;
import dev.lavalink.youtube.clients.skeleton.Client;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Resolves configured YouTube InnerTube client names from {@code application.yml} to {@code youtube-source} clients.
 */
public final class YoutubeClientResolver {
    private static final Logger log = LoggerFactory.getLogger(YoutubeClientResolver.class);

    private YoutubeClientResolver() {
    }

    public static Client[] resolveAll(List<String> names) {
        List<Client> resolved = new ArrayList<>();
        if (names != null) {
            for (String name : names) {
                fromName(name).ifPresentOrElse(
                        resolved::add,
                        () -> log.warn("Không nhận diện được YouTube client '{}', bỏ qua", name)
                );
            }
        }
        if (resolved.isEmpty()) {
            log.warn("Danh sách youtube.clients rỗng, dùng mặc định [MUSIC, WEBEMBEDDED, MWEB, IOS, ANDROID_VR, WEB, TVHTML5SIMPLY]");
            return new Client[]{
                    new MusicWithThumbnail(),
                    new WebEmbeddedWithThumbnail(),
                    new MWebWithThumbnail(),
                    new IosWithThumbnail(),
                    new AndroidVrWithThumbnail(),
                    new WebWithThumbnail(),
                    new TvHtml5SimplyWithThumbnail()
            };
        }
        return resolved.toArray(Client[]::new);
    }

    public static Optional<Client> fromName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return Optional.empty();
        }
        String key = rawName.trim().toUpperCase(Locale.ROOT).replace("-", "_");
        return switch (key) {
            case "MUSIC" -> Optional.of(new MusicWithThumbnail());
            case "WEB" -> Optional.of(new WebWithThumbnail());
            case "WEBEMBEDDED", "WEB_EMBEDDED" -> Optional.of(new WebEmbeddedWithThumbnail());
            case "TVHTML5EMBEDDED", "TV_HTML5_EMBEDDED", "TVHTML5SIMPLY", "TV_HTML5_SIMPLY", "TVHTML5" ->
                    Optional.of(new TvHtml5SimplyWithThumbnail());
            case "TV" -> Optional.of(new Tv());
            case "ANDROID_VR", "ANDROIDVR" -> Optional.of(new AndroidVrWithThumbnail());
            case "ANDROID" -> Optional.of(new AndroidWithThumbnail());
            case "ANDROID_MUSIC", "ANDROIDMUSIC" -> Optional.of(new AndroidMusicWithThumbnail());
            case "IOS" -> Optional.of(new IosWithThumbnail());
            case "MWEB", "M_WEB" -> Optional.of(new MWebWithThumbnail());
            default -> Optional.empty();
        };
    }
}
