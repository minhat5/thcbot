package vn.thcbot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.bootstrap.Bootstrap;

/**
 * Application entry point. Delegates startup entirely to {@link Bootstrap}.
 */
public final class App {
    private static final Logger log = LoggerFactory.getLogger(App.class);

    private App() {
    }

    public static void main(String[] args) {
        try {
            Bootstrap.start();
        } catch (IllegalStateException e) {
            log.error("Lỗi cấu hình khởi động: {}", e.getMessage());
            System.exit(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Bot bị gián đoạn khi khởi động", e);
            System.exit(1);
        } catch (Throwable t) {
            log.error("Lỗi nghiêm trọng khi khởi động THCBot", t);
            System.exit(1);
        }
    }
}
