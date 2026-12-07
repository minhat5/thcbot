package vn.thcbot.antiscam.domain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.config.GuildSettings;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages global phishing domain blocklists with local disk fallback and background refresh.
 */
public final class DomainBlocklist implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(DomainBlocklist.class);
    private static final Pattern JSON_STRING_PATTERN = Pattern.compile("\"([a-zA-Z0-9._-]+\\.[a-zA-Z]{2,})\"");

    private final Path localDir;
    private final List<String> sources;
    private final AtomicReference<Set<String>> globalDomains = new AtomicReference<>(Set.of());
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final ScheduledExecutorService scheduler;
    private final HttpClient httpClient;
    private final Consumer<String> ownerAlertCallback;

    public DomainBlocklist(Path localDir, List<String> sources, Duration refreshInterval, Consumer<String> ownerAlertCallback) {
        this.localDir = localDir;
        this.sources = sources == null ? List.of() : List.copyOf(sources);
        this.ownerAlertCallback = ownerAlertCallback != null ? ownerAlertCallback : msg -> {};
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "antiscam-blocklist-refresher");
            t.setDaemon(true);
            return t;
        });

        loadLocalCache();
        if (!this.sources.isEmpty()) {
            long periodSec = Math.max(60, refreshInterval.toSeconds());
            this.scheduler.scheduleAtFixedRate(this::safeRefresh, 0, periodSec, TimeUnit.SECONDS);
        }
    }

    /**
     * Checks whether {@code normalizedDomain} is blocked for the given guild.
     * {@code allowedDomains} (global and guild-level) always take precedence over blocklists.
     */
    public boolean isBlocked(String normalizedDomain, GuildSettings settings, Set<String> globalAllowed) {
        return isBlocked(normalizedDomain, normalizedDomain, settings, globalAllowed);
    }

    public boolean isBlocked(String normalizedDomain, String rawHost, GuildSettings settings, Set<String> globalAllowed) {
        if (normalizedDomain == null || normalizedDomain.isBlank()) {
            return false;
        }
        String d = UrlExtractor.normalizeDomain(normalizedDomain);
        if (d.isEmpty()) {
            return false;
        }
        boolean pureAsciiHost = rawHost != null && !rawHost.contains("xn--") && rawHost.chars().allMatch(c -> c <= 127);
        if (pureAsciiHost && (globalAllowed.contains(d) || settings.allowedDomains().contains(d))) {
            return false;
        }
        return settings.blockedDomains().contains(d) || globalDomains.get().contains(d);
    }

    public void addGlobalDomain(String domain) {
        String normalized = UrlExtractor.normalizeDomain(domain);
        if (normalized.isEmpty()) {
            return;
        }
        Set<String> updated = new HashSet<>(globalDomains.get());
        updated.add(normalized);
        globalDomains.set(Set.copyOf(updated));
        persistOwnerCustomFile(normalized);
    }

    public int size() {
        return globalDomains.get().size();
    }

    void loadLocalCache() {
        if (localDir == null || !Files.isDirectory(localDir)) {
            return;
        }
        Set<String> loaded = new HashSet<>();
        try (var stream = Files.list(localDir)) {
            for (Path file : stream.toList()) {
                if (Files.isRegularFile(file) && file.getFileName().toString().endsWith(".txt")) {
                    parseLines(Files.readString(file, StandardCharsets.UTF_8), loaded);
                }
            }
            if (!loaded.isEmpty()) {
                globalDomains.set(Set.copyOf(loaded));
                log.info("Đã nạp {} domain từ cache local {}", loaded.size(), localDir);
            }
        } catch (IOException e) {
            log.warn("Không đọc được cache blocklist từ {}: {}", localDir, e.getMessage());
        }
    }

    private void safeRefresh() {
        try {
            refreshNow();
            consecutiveFailures.set(0);
        } catch (Exception e) {
            int fails = consecutiveFailures.incrementAndGet();
            log.warn("Tải blocklist thất bại (lần {}): {}", fails, e.getMessage());
            if (fails == 3) {
                ownerAlertCallback.accept("⚠️ Tải domain blocklist anti-scam thất bại 3 lần liên tiếp: " + e.getMessage());
            }
        }
    }

    void refreshNow() throws IOException, InterruptedException {
        if (sources.isEmpty()) {
            return;
        }
        Set<String> merged = new HashSet<>();
        // Preserve owner custom file if present
        Path customFile = localDir.resolve("custom-owner.txt");
        if (Files.isRegularFile(customFile)) {
            parseLines(Files.readString(customFile, StandardCharsets.UTF_8), merged);
        }

        int successCount = 0;
        IOException lastError = null;
        for (int i = 0; i < sources.size(); i++) {
            String sourceUrl = sources.get(i);
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(sourceUrl))
                        .timeout(Duration.ofSeconds(15))
                        .header("User-Agent", "THCBot/1.0")
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    Set<String> fromSource = new HashSet<>();
                    parseBody(resp.body(), fromSource);
                    merged.addAll(fromSource);
                    saveSourceCache(i, fromSource);
                    successCount++;
                } else {
                    lastError = new IOException("HTTP " + resp.statusCode() + " từ " + sourceUrl);
                }
            } catch (IOException e) {
                lastError = e;
            }
        }
        if (successCount == 0 && lastError != null) {
            throw lastError;
        }
        if (!merged.isEmpty()) {
            globalDomains.set(Set.copyOf(merged));
            log.info("Đã cập nhật blocklist: {} domain từ {} nguồn", merged.size(), successCount);
        }
    }

    static void parseBody(String body, Set<String> out) {
        if (body == null || body.isBlank()) {
            return;
        }
        String trimmed = body.trim();
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            Matcher m = JSON_STRING_PATTERN.matcher(trimmed);
            while (m.find()) {
                String d = UrlExtractor.normalizeDomain(m.group(1));
                if (!d.isEmpty()) {
                    out.add(d);
                }
            }
        } else {
            parseLines(trimmed, out);
        }
    }

    private static void parseLines(String content, Set<String> out) {
        for (String line : content.split("\\R")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) {
                continue;
            }
            // Support hosts-file format ("0.0.0.0 evil.com") or plain domains
            String[] parts = t.split("\\s+");
            String candidate = parts.length >= 2 && (parts[0].equals("0.0.0.0") || parts[0].equals("127.0.0.1"))
                    ? parts[1]
                    : parts[0];
            String d = UrlExtractor.normalizeDomain(candidate.toLowerCase(Locale.ROOT));
            if (!d.isEmpty() && d.contains(".")) {
                out.add(d);
            }
        }
    }

    private void saveSourceCache(int index, Set<String> domains) {
        if (localDir == null || domains.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(localDir);
            Path out = localDir.resolve("source-" + index + ".txt");
            Files.writeString(out, String.join("\n", domains), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Không ghi được cache blocklist: {}", e.getMessage());
        }
    }

    private void persistOwnerCustomFile(String domain) {
        if (localDir == null) {
            return;
        }
        try {
            Files.createDirectories(localDir);
            Path file = localDir.resolve("custom-owner.txt");
            Files.writeString(file, domain + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.warn("Không ghi được custom-owner blocklist: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
