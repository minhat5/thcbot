package vn.thcbot.music.source;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.DefaultAudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManagers;
import com.sedmelluq.discord.lavaplayer.source.http.HttpAudioSourceManager;
import dev.lavalink.youtube.YoutubeAudioSourceManager;
import dev.lavalink.youtube.YoutubeSourceOptions;
import dev.lavalink.youtube.clients.Web;
import dev.lavalink.youtube.clients.skeleton.Client;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.thcbot.config.BotConfig;
import vn.thcbot.config.MusicConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Configures {@link AudioPlayerManager} with {@code dev.lavalink.youtube:v2} and excludes Lavaplayer's deprecated YouTube source.
 */
public final class AudioSourceFactory {
    private static final Logger log = LoggerFactory.getLogger(AudioSourceFactory.class);

    public AudioPlayerManager create(BotConfig botConfig) {
        MusicConfig cfg = botConfig.music();
        AudioPlayerManager pm = new DefaultAudioPlayerManager();

        if (cfg.allowedSources().contains("youtube")) {
            Client[] clients = YoutubeClientResolver.resolveAll(cfg.youtube().clients());
            YoutubeSourceOptions options = new YoutubeSourceOptions()
                    .setAllowSearch(true)
                    .setAllowDirectVideoIds(true)
                    .setAllowDirectPlaylistIds(true);

            YoutubeAudioSourceManager yt = new YoutubeAudioSourceManager(options, clients);
            int pages = Math.max(1, (int) Math.ceil(cfg.maxPlaylistSize() / 100.0));
            yt.setPlaylistPageCount(pages);

            if (cfg.youtube().oauthEnabled() && botConfig.youtubeOAuthRefreshToken().isPresent()) {
                try {
                    yt.useOauth2(botConfig.youtubeOAuthRefreshToken().get(), true);
                    log.info("Đã bật YouTube OAuth2 (tài khoản phụ)");
                } catch (Exception e) {
                    log.warn("Khởi tạo YouTube OAuth2 thất bại: {}", e.getMessage());
                }
            }

            if (botConfig.youtubePoToken().isPresent() && botConfig.youtubeVisitorData().isPresent()) {
                Web.setPoTokenAndVisitorData(botConfig.youtubePoToken().get(), botConfig.youtubeVisitorData().get());
                log.info("Đã cấu hình poToken + visitorData cho YouTube Web client");
            }

            pm.registerSourceManager(yt);
        }

        List<Class<? extends AudioSourceManager>> excluded = new ArrayList<>();
        // Always exclude Lavaplayer's deprecated built-in YouTube source
        excluded.add(com.sedmelluq.discord.lavaplayer.source.youtube.YoutubeAudioSourceManager.class);
        if (!cfg.allowHttpSource()) {
            excluded.add(HttpAudioSourceManager.class);
        }

        @SuppressWarnings("unchecked")
        Class<? extends AudioSourceManager>[] excludeArr = excluded.toArray(Class[]::new);
        AudioSourceManagers.registerRemoteSources(pm, excludeArr);

        pm.getConfiguration().setFilterHotSwapEnabled(true);
        return pm;
    }

    public static String youtubeSourceVersion() {
        Package pkg = YoutubeAudioSourceManager.class.getPackage();
        String impl = pkg != null ? pkg.getImplementationVersion() : null;
        return impl != null ? impl : "dev.lavalink.youtube:v2";
    }
}
