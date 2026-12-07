package vn.thcbot.music.source;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class PoTokenRefresherTest {

    @Test
    void parsesBgutilAndLegacyJsonPayloads() {
        var bgutil = PoTokenRefresher.parseResponse(
                "{\"poToken\":\"po-123\",\"contentBinding\":\"vis-456\",\"expiresAt\":\"2026-12-08T00:00:00Z\"}");
        assertThat(bgutil).contains(new PoTokenRefresher.TokenPair("po-123", "vis-456"));

        var legacy = PoTokenRefresher.parseResponse(
                "{\"po_token\":\"po-999\",\"visitor_data\":\"vis-888\"}");
        assertThat(legacy).contains(new PoTokenRefresher.TokenPair("po-999", "vis-888"));

        assertThat(PoTokenRefresher.parseResponse("{\"poToken\":\"only-one\"}")).isEmpty();
        assertThat(PoTokenRefresher.parseResponse("not-json")).isEmpty();
    }

    @Test
    void fetchesTokenFromHttpEndpointAndAppliesIt() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/get_pot", exchange -> {
            byte[] body = "{\"poToken\":\"live-po\",\"contentBinding\":\"live-vd\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        AtomicReference<String> appliedPo = new AtomicReference<>();
        AtomicReference<String> appliedVd = new AtomicReference<>();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/get_pot";

        try (PoTokenRefresher refresher = new PoTokenRefresher(
                Optional.of(url),
                Duration.ofHours(4),
                (po, vd) -> {
                    appliedPo.set(po);
                    appliedVd.set(vd);
                })) {
            boolean ok = refresher.refreshNow();
            assertThat(ok).isTrue();
            assertThat(appliedPo.get()).isEqualTo("live-po");
            assertThat(appliedVd.get()).isEqualTo("live-vd");
            assertThat(refresher.status().enabled()).isTrue();
            assertThat(refresher.status().refreshCount()).isEqualTo(1L);
            assertThat(refresher.status().lastError()).isNull();
        } finally {
            server.stop(0);
        }
    }
}
