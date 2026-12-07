package vn.thcbot.music.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.lavalink.youtube.clients.Web;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/**
 * Periodically fetches fresh YouTube {@code poToken} and {@code visitorData} from a configured HTTP provider
 * (such as {@code bgutil-ytdlp-pot-provider} running on Docker) and applies them to {@link Web}.
 */
public final class PoTokenRefresher implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PoTokenRefresher.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record TokenPair(String poToken, String visitorData) {
    }

    public record Status(
            boolean enabled,
            Instant lastUpdatedAt,
            long refreshCount,
            String lastError
    ) {
    }

    private final Optional<String> providerUrl;
    private final BiConsumer<String, String> tokenApplier;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;

    private final AtomicReference<Instant> lastUpdatedAt = new AtomicReference<>();
    private final AtomicLong refreshCount = new AtomicLong();
    private final AtomicReference<String> lastError = new AtomicReference<>();

    public PoTokenRefresher(Optional<String> providerUrl, Duration refreshInterval) {
        this(providerUrl, refreshInterval, Web::setPoTokenAndVisitorData);
    }

    PoTokenRefresher(
            Optional<String> providerUrl,
            Duration refreshInterval,
            BiConsumer<String, String> tokenApplier
    ) {
        this.providerUrl = providerUrl.map(String::trim).filter(s -> !s.isEmpty());
        this.tokenApplier = tokenApplier;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        if (this.providerUrl.isPresent()) {
            this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "yt-potoken-refresher");
                t.setDaemon(true);
                return t;
            });
            long periodSec = Math.max(300, refreshInterval.toSeconds());
            this.scheduler.scheduleAtFixedRate(this::safeRefreshWithInitialRetry, 5, periodSec, TimeUnit.SECONDS);
            log.info("Đã bật tự động làm mới poToken từ {} (chu kỳ {}s)", this.providerUrl.get(), periodSec);
        } else {
            this.scheduler = null;
        }
    }

    public Status status() {
        return new Status(
                providerUrl.isPresent(),
                lastUpdatedAt.get(),
                refreshCount.get(),
                lastError.get()
        );
    }

    private void safeRefreshWithInitialRetry() {
        if (!refreshNow() && scheduler != null && !scheduler.isShutdown() && refreshCount.get() == 0) {
            scheduler.schedule(this::refreshNow, 30, TimeUnit.SECONDS);
        }
    }

    public boolean refreshNow() {
        if (providerUrl.isEmpty()) {
            return false;
        }
        String url = providerUrl.get();
        try {
            HttpResponse<String> resp = sendPost(url);
            if (resp.statusCode() == 404 || resp.statusCode() == 405) {
                resp = sendGet(url);
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IOException("HTTP " + resp.statusCode());
            }
            TokenPair pair = parseResponse(resp.body())
                    .orElseThrow(() -> new IOException("Response thiếu poToken hoặc visitorData/contentBinding"));
            tokenApplier.accept(pair.poToken(), pair.visitorData());
            lastUpdatedAt.set(Instant.now());
            refreshCount.incrementAndGet();
            lastError.set(null);
            log.info("Đã làm mới poToken + visitorData thành công từ provider (lần #{})", refreshCount.get());
            return true;
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            lastError.set(msg);
            log.warn("Không lấy được poToken từ {}: {}", url, msg);
            return false;
        }
    }

    private HttpResponse<String> sendPost(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("User-Agent", "THCBot/1.0")
                .POST(HttpRequest.BodyPublishers.ofString("{\"bypass_cache\":false}", StandardCharsets.UTF_8))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> sendGet(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "THCBot/1.0")
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    static Optional<TokenPair> parseResponse(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            String poToken = firstNonBlankText(root, "poToken", "po_token", "potoken");
            String visitorData = firstNonBlankText(root,
                    "visitorData", "visitor_data", "contentBinding", "content_binding");
            if (poToken == null || visitorData == null) {
                return Optional.empty();
            }
            return Optional.of(new TokenPair(poToken, visitorData));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static String firstNonBlankText(JsonNode root, String... keys) {
        for (String key : keys) {
            JsonNode node = root.get(key);
            if (node != null && node.isTextual()) {
                String v = node.asText().trim();
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return null;
    }

    @Override
    public void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
