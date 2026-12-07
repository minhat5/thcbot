package vn.thcbot.music.model;

import vn.thcbot.config.MusicConfig;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure URL/query classifier implementing {@code docs/03-music-business.md §4.1}.
 * Always strips timestamp {@code t=} parameters so YouTube videos play from the beginning.
 */
public final class QueryClassifier {
    private static final Pattern YOUTUBE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Set<String> YOUTUBE_HOSTS = Set.of(
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be"
    );
    private static final Set<String> PRIVATE_PLAYLIST_IDS = Set.of("LL", "WL");

    private QueryClassifier() {
    }

    public sealed interface ClassifiedQuery {
        record SingleVideo(String normalizedUrl, String videoId) implements ClassifiedQuery {
        }

        record VideoInPlaylist(String videoUrl, String videoId, String playlistUrl, String playlistId)
                implements ClassifiedQuery {
        }

        record PlaylistUrl(String playlistUrl, String playlistId) implements ClassifiedQuery {
        }

        record MixVideoOnly(String videoUrl, String videoId) implements ClassifiedQuery {
        }

        record PrivateSystemPlaylist(String listId) implements ClassifiedQuery {
        }

        record ExternalUrl(String url, String sourceName) implements ClassifiedQuery {
        }

        record DirectHttpUrl(String url) implements ClassifiedQuery {
        }

        record RejectedUrl(String messageKey) implements ClassifiedQuery {
        }

        record SearchQuery(String normalizedQuery) implements ClassifiedQuery {
        }
    }

    public static ClassifiedQuery classify(String rawInput, MusicConfig cfg) {
        if (rawInput == null || rawInput.isBlank()) {
            return new ClassifiedQuery.SearchQuery("");
        }
        String input = rawInput.trim();
        if (input.startsWith("<") && input.endsWith(">") && input.length() > 2) {
            input = input.substring(1, input.length() - 1).trim();
        }

        if (!looksLikeUrl(input)) {
            return new ClassifiedQuery.SearchQuery(normalizeSearch(input));
        }

        URI uri;
        try {
            uri = URI.create(input);
        } catch (IllegalArgumentException e) {
            return new ClassifiedQuery.SearchQuery(normalizeSearch(input));
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return new ClassifiedQuery.RejectedUrl("music.error.http_blocked");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) {
            return new ClassifiedQuery.RejectedUrl("music.error.http_blocked");
        }

        if (YOUTUBE_HOSTS.contains(host)) {
            if (!cfg.allowedSources().contains("youtube")) {
                return new ClassifiedQuery.RejectedUrl("music.error.source_disabled");
            }
            return classifyYouTubeUri(uri, host, cfg);
        }

        if (host.equals("soundcloud.com") || host.endsWith(".soundcloud.com") || host.equals("on.soundcloud.com")) {
            if (!cfg.allowedSources().contains("soundcloud")) {
                return new ClassifiedQuery.RejectedUrl("music.error.source_disabled");
            }
            return new ClassifiedQuery.ExternalUrl(input, "soundcloud");
        }

        if (host.equals("bandcamp.com") || host.endsWith(".bandcamp.com")) {
            if (!cfg.allowedSources().contains("bandcamp")) {
                return new ClassifiedQuery.RejectedUrl("music.error.source_disabled");
            }
            return new ClassifiedQuery.ExternalUrl(input, "bandcamp");
        }

        if (!cfg.allowHttpSource()) {
            return new ClassifiedQuery.RejectedUrl("music.error.http_disabled");
        }
        if (isBlockedInternalHost(host)) {
            return new ClassifiedQuery.RejectedUrl("music.error.http_blocked");
        }
        return new ClassifiedQuery.DirectHttpUrl(input);
    }

    private static ClassifiedQuery classifyYouTubeUri(URI uri, String host, MusicConfig cfg) {
        Map<String, String> params = parseQueryParams(uri.getRawQuery());
        String path = uri.getPath() == null ? "" : uri.getPath();

        String videoId = null;
        if ("youtu.be".equals(host)) {
            String seg = path.startsWith("/") ? path.substring(1) : path;
            int slash = seg.indexOf('/');
            String candidate = slash >= 0 ? seg.substring(0, slash) : seg;
            if (isValidVideoId(candidate)) {
                videoId = candidate;
            }
        } else if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
            String[] parts = path.split("/");
            if (parts.length >= 3 && isValidVideoId(parts[2])) {
                videoId = parts[2];
            }
        } else if (params.containsKey("v") && isValidVideoId(params.get("v"))) {
            videoId = params.get("v");
        }

        String listId = params.get("list");
        boolean isMix = (listId != null && listId.startsWith("RD")) || "1".equals(params.get("start_radio"));

        if (listId != null && PRIVATE_PLAYLIST_IDS.contains(listId.toUpperCase(Locale.ROOT))) {
            return new ClassifiedQuery.PrivateSystemPlaylist(listId.toUpperCase(Locale.ROOT));
        }

        // Ignore &t= / &start= completely so videos always start at 00:00
        if (videoId != null) {
            String cleanVideoUrl = "https://www.youtube.com/watch?v=" + videoId;
            if (isMix && !cfg.allowMixPlaylist()) {
                return new ClassifiedQuery.MixVideoOnly(cleanVideoUrl, videoId);
            }
            if (listId != null && !listId.isBlank()) {
                String cleanPlaylistUrl = "https://www.youtube.com/playlist?list=" + listId;
                return new ClassifiedQuery.VideoInPlaylist(cleanVideoUrl, videoId, cleanPlaylistUrl, listId);
            }
            return new ClassifiedQuery.SingleVideo(cleanVideoUrl, videoId);
        }

        if ((path.equals("/playlist") || listId != null) && listId != null && !listId.isBlank()) {
            if (isMix && !cfg.allowMixPlaylist()) {
                return new ClassifiedQuery.RejectedUrl("music.info.mix_ignored");
            }
            return new ClassifiedQuery.PlaylistUrl("https://www.youtube.com/playlist?list=" + listId, listId);
        }

        return new ClassifiedQuery.RejectedUrl("music.error.http_blocked");
    }

    private static boolean isValidVideoId(String id) {
        return id != null && YOUTUBE_ID_PATTERN.matcher(id).matches();
    }

    public static String normalizeSearch(String query) {
        return query.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    private static boolean looksLikeUrl(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    static boolean isBlockedInternalHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) {
            return true;
        }
        // Strip IPv6 brackets if present
        String bare = h.startsWith("[") && h.endsWith("]") ? h.substring(1, h.length() - 1) : h;
        // Quick IPv4 / IP literal check without performing DNS resolution on arbitrary user hostnames
        if (isIpLiteral(bare)) {
            try {
                InetAddress addr = InetAddress.getByName(bare);
                return addr.isAnyLocalAddress()
                        || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()
                        || addr.isMulticastAddress()
                        || isCgnatOrUniqueLocal(addr);
            } catch (Exception e) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIpLiteral(String host) {
        if (host.contains(":")) {
            return true;
        }
        String[] octets = host.split("\\.");
        if (octets.length != 4) {
            return false;
        }
        for (String o : octets) {
            if (o.isEmpty() || o.length() > 3) {
                return false;
            }
            for (int i = 0; i < o.length(); i++) {
                if (!Character.isDigit(o.charAt(i))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isCgnatOrUniqueLocal(InetAddress addr) {
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 100.64.0.0/10 (CGNAT) or 0.0.0.0/8
            return b0 == 0 || (b0 == 100 && b1 >= 64 && b1 <= 127);
        }
        if (bytes.length == 16) {
            // fc00::/7 Unique Local Address
            return (bytes[0] & 0xFE) == 0xFC;
        }
        return false;
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.putIfAbsent(key, value);
            }
        }
        return map;
    }
}
