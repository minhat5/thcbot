package vn.thcbot.config;

import org.yaml.snakeyaml.Yaml;
import vn.thcbot.common.TimeFormat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Loads {@link BotConfig} from {@code .env}, OS environment variables, and {@code application.yml}.
 */
public final class ConfigLoader {
    private static final Path DEFAULT_ENV_PATH = Path.of(".env");
    private static final Path DEFAULT_YAML_PATH = Path.of("config", "application.yml");

    private ConfigLoader() {
    }

    public static BotConfig load() {
        return load(DEFAULT_ENV_PATH, DEFAULT_YAML_PATH, System.getenv());
    }

    public static BotConfig load(Path envPath, Path yamlPath, Map<String, String> systemEnv) {
        Map<String, String> env = new HashMap<>(readDotEnv(envPath));
        // OS environment variables always override .env
        env.putAll(systemEnv);

        String token = trimToNull(env.get("DISCORD_TOKEN"));
        if (token == null) {
            throw new IllegalStateException("Thiếu biến môi trường bắt buộc: DISCORD_TOKEN");
        }

        OptionalLong ownerId = parseOptionalLong(env.get("OWNER_ID"), "OWNER_ID");
        OptionalLong devGuildId = parseOptionalLong(env.get("DEV_GUILD_ID"), "DEV_GUILD_ID");
        String dbPath = Optional.ofNullable(trimToNull(env.get("DATABASE_PATH"))).orElse("data/thcbot.db");
        String logLevel = Optional.ofNullable(trimToNull(env.get("LOG_LEVEL"))).orElse("INFO");

        Optional<String> oauthToken = Optional.ofNullable(trimToNull(env.get("YOUTUBE_OAUTH_REFRESH_TOKEN")));
        Optional<String> poToken = Optional.ofNullable(trimToNull(env.get("YOUTUBE_PO_TOKEN")));
        Optional<String> visitorData = Optional.ofNullable(trimToNull(env.get("YOUTUBE_VISITOR_DATA")));
        Optional<String> poTokenProviderUrl = Optional.ofNullable(trimToNull(env.get("YOUTUBE_PO_TOKEN_PROVIDER_URL")));
        Optional<String> remoteCipherUrl = Optional.ofNullable(trimToNull(env.get("YOUTUBE_REMOTE_CIPHER_URL")));
        Optional<String> remoteCipherPassword = Optional.ofNullable(trimToNull(env.get("YOUTUBE_REMOTE_CIPHER_PASSWORD")));

        Map<String, Object> root = loadYamlRoot(yamlPath);
        MusicConfig music = parseMusic(asMap(root.get("music")));
        AntiScamConfig antiscam = parseAntiScam(asMap(root.get("antiscam")));

        return new BotConfig(
                token,
                ownerId,
                devGuildId,
                dbPath,
                logLevel,
                oauthToken,
                poToken,
                visitorData,
                poTokenProviderUrl,
                remoteCipherUrl,
                remoteCipherPassword,
                music,
                antiscam
        );
    }

    static Map<String, String> readDotEnv(Path envPath) {
        Map<String, String> result = new HashMap<>();
        if (envPath == null || !Files.isRegularFile(envPath)) {
            return result;
        }
        try {
            for (String rawLine : Files.readAllLines(envPath, StandardCharsets.UTF_8)) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim();
                if ((val.startsWith("\"") && val.endsWith("\"")) || (val.startsWith("'") && val.endsWith("'"))) {
                    if (val.length() >= 2) {
                        val = val.substring(1, val.length() - 1);
                    }
                } else {
                    int commentIdx = val.indexOf(" #");
                    if (commentIdx >= 0) {
                        val = val.substring(0, commentIdx).trim();
                    }
                }
                result.put(key, val);
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được file .env: " + envPath, e);
        }
    }

    private static Map<String, Object> loadYamlRoot(Path yamlPath) {
        Yaml yaml = new Yaml();
        if (yamlPath != null && Files.isRegularFile(yamlPath)) {
            try (InputStream is = Files.newInputStream(yamlPath)) {
                Object loaded = yaml.load(is);
                return asMap(loaded);
            } catch (IOException e) {
                throw new IllegalStateException("Không đọc được file cấu hình: " + yamlPath, e);
            }
        }
        try (InputStream is = ConfigLoader.class.getResourceAsStream("/application.yml")) {
            if (is == null) {
                throw new IllegalStateException("Không tìm thấy config/application.yml hoặc /application.yml trên classpath");
            }
            return asMap(yaml.load(is));
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được /application.yml mặc định", e);
        }
    }

    private static MusicConfig parseMusic(Map<String, Object> m) {
        Map<String, Object> ytMap = asMap(m.get("youtube"));
        Map<String, Object> cbMap = asMap(ytMap.get("circuit-breaker"));

        MusicConfig.CircuitBreakerConfig cb = new MusicConfig.CircuitBreakerConfig(
                getInt(cbMap, "failure-threshold", 5),
                getDuration(cbMap, "window", Duration.ofMinutes(2)),
                getDuration(cbMap, "initial-backoff", Duration.ofMinutes(5)),
                getDuration(cbMap, "max-backoff", Duration.ofHours(2))
        );

        String fallbackRaw = trimToNull(getString(ytMap, "fallback-search", "scsearch"));
        MusicConfig.YoutubeConfig yt = new MusicConfig.YoutubeConfig(
                getStringList(ytMap, "clients", List.of("MUSIC", "WEBEMBEDDED", "MWEB", "IOS", "ANDROID_VR", "WEB", "TVHTML5SIMPLY")),
                getBoolean(ytMap, "oauth-enabled", false),
                getDuration(ytMap, "po-token-refresh", Duration.ofHours(4)),
                getDuration(ytMap, "search-cache-ttl", Duration.ofHours(6)),
                getInt(ytMap, "search-cache-size", 5000),
                getDuration(ytMap, "metadata-cache-ttl", Duration.ofHours(24)),
                getDouble(ytMap, "global-rate-limit-per-sec", 3.0),
                getInt(ytMap, "global-rate-limit-burst", 5),
                cb,
                Optional.ofNullable(fallbackRaw)
        );

        return new MusicConfig(
                getInt(m, "max-queue-size", 200),
                getInt(m, "max-user-tracks", 25),
                getInt(m, "max-playlist-size", 100),
                getInt(m, "max-user-playlists", 2),
                getDuration(m, "playlist-cooldown", Duration.ofSeconds(30)),
                getDuration(m, "playlist-cache-ttl", Duration.ofHours(1)),
                getDuration(m, "add-playlist-button-timeout", Duration.ofSeconds(60)),
                getBoolean(m, "allow-mix-playlist", false),
                lowerSet(getStringList(m, "allowed-sources", List.of("youtube", "soundcloud", "bandcamp"))),
                getBoolean(m, "allow-http-source", false),
                getDuration(m, "max-track-duration", Duration.ofHours(3)),
                getBoolean(m, "allow-livestream", true),
                getInt(m, "default-volume", 60),
                getDuration(m, "idle-timeout", Duration.ofMinutes(3)),
                getDuration(m, "empty-channel-timeout", Duration.ofMinutes(1)),
                getDuration(m, "paused-timeout", Duration.ofMinutes(10)),
                getDouble(m, "vote-skip-ratio", 0.5),
                getDuration(m, "command-cooldown", Duration.ofSeconds(3)),
                yt
        );
    }

    private static AntiScamConfig parseAntiScam(Map<String, Object> a) {
        Map<String, Object> thMap = asMap(a.get("thresholds"));
        Map<String, Object> dupMap = asMap(a.get("duplicate"));

        AntiScamConfig.ThresholdsConfig thresholds = new AntiScamConfig.ThresholdsConfig(
                getInt(thMap, "suspicious", 30),
                getInt(thMap, "likely-scam", 60),
                getInt(thMap, "scam", 90)
        );
        AntiScamConfig.DuplicateConfig dup = new AntiScamConfig.DuplicateConfig(
                getInt(dupMap, "cross-channel-count", 3),
                getDuration(dupMap, "cross-channel-window", Duration.ofSeconds(60)),
                getInt(dupMap, "same-channel-count", 4),
                getDuration(dupMap, "same-channel-window", Duration.ofSeconds(30))
        );

        return new AntiScamConfig(
                getBoolean(a, "enabled-by-default", true),
                thresholds,
                getInt(a, "strict-mode-offset", 15),
                getDuration(a, "timeout-likely-scam", Duration.ofMinutes(10)),
                getDuration(a, "timeout-scam", Duration.ofHours(24)),
                getDuration(a, "purge-window", Duration.ofMinutes(2)),
                dup,
                getDuration(a, "new-account-age", Duration.ofDays(7)),
                getDuration(a, "new-member-age", Duration.ofHours(24)),
                getInt(a, "mass-mention-threshold", 5),
                getDuration(a, "blocklist-refresh", Duration.ofHours(6)),
                getStringList(a, "blocklist-sources", List.of()),
                lowerSet(getStringList(a, "allowed-domains", List.of())),
                lowerSet(getStringList(a, "protected-brands", List.of("discord", "steam", "nitro"))),
                getStringList(a, "scam-keywords", List.of()).stream()
                        .map(s -> s.toLowerCase(Locale.ROOT).trim())
                        .filter(s -> !s.isEmpty())
                        .toList(),
                getDuration(a, "log-retention", Duration.ofDays(30))
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            Map<String, Object> out = new HashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null) {
                    out.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            return out;
        }
        return Map.of();
    }

    private static int getInt(Map<String, Object> m, String key, int def) {
        Object val = m.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            return Integer.parseInt(s.trim());
        }
        return def;
    }

    private static double getDouble(Map<String, Object> m, String key, double def) {
        Object val = m.get(key);
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            return Double.parseDouble(s.trim());
        }
        return def;
    }

    private static boolean getBoolean(Map<String, Object> m, String key, boolean def) {
        Object val = m.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s && !s.isBlank()) {
            return Boolean.parseBoolean(s.trim());
        }
        return def;
    }

    private static String getString(Map<String, Object> m, String key, String def) {
        Object val = m.get(key);
        return val == null ? def : String.valueOf(val);
    }

    private static Duration getDuration(Map<String, Object> m, String key, Duration def) {
        Object val = m.get(key);
        if (val == null) {
            return def;
        }
        if (val instanceof Number n) {
            return Duration.ofSeconds(n.longValue());
        }
        String str = String.valueOf(val).trim();
        return str.isEmpty() ? def : TimeFormat.parseConfigDuration(str);
    }

    private static List<String> getStringList(Map<String, Object> m, String key, List<String> def) {
        Object val = m.get(key);
        if (val instanceof List<?> list) {
            return list.stream()
                    .filter(item -> item != null && !String.valueOf(item).isBlank())
                    .map(item -> String.valueOf(item).trim())
                    .toList();
        }
        return def;
    }

    private static Set<String> lowerSet(List<String> items) {
        Set<String> set = new LinkedHashSet<>();
        for (String s : items) {
            if (!s.isBlank()) {
                set.add(s.toLowerCase(Locale.ROOT).trim());
            }
        }
        return Set.copyOf(set);
    }

    private static OptionalLong parseOptionalLong(String raw, String key) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(trimmed));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Biến môi trường " + key + " phải là số nguyên hợp lệ");
        }
    }

    private static String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }
}
