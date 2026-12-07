package vn.thcbot.music.model;

import org.junit.jupiter.api.Test;
import vn.thcbot.config.ConfigLoader;
import vn.thcbot.config.MusicConfig;
import vn.thcbot.music.model.QueryClassifier.ClassifiedQuery;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class QueryClassifierTest {

    private final MusicConfig config = ConfigLoader.load(
            null,
            Path.of("config/application.yml"),
            Map.of("DISCORD_TOKEN", "dummy-token")
    ).music();

    @Test
    void classifiesStandardYoutubeLinksAndStripsTimestamp() {
        var q1 = QueryClassifier.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90s", config);
        assertThat(q1).isInstanceOf(ClassifiedQuery.SingleVideo.class);
        assertThat(((ClassifiedQuery.SingleVideo) q1).normalizedUrl())
                .isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");

        var q2 = QueryClassifier.classify("https://youtu.be/dQw4w9WgXcQ?t=1m30s", config);
        assertThat(q2).isInstanceOf(ClassifiedQuery.SingleVideo.class);
        assertThat(((ClassifiedQuery.SingleVideo) q2).normalizedUrl())
                .isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");

        var q3 = QueryClassifier.classify("https://youtube.com/shorts/dQw4w9WgXcQ", config);
        assertThat(q3).isInstanceOf(ClassifiedQuery.SingleVideo.class);

        var q4 = QueryClassifier.classify("https://music.youtube.com/watch?v=dQw4w9WgXcQ", config);
        assertThat(q4).isInstanceOf(ClassifiedQuery.SingleVideo.class);
    }

    @Test
    void classifiesPurePlaylistAndVideoInPlaylist() {
        var pl = QueryClassifier.classify("https://www.youtube.com/playlist?list=PL1234567890", config);
        assertThat(pl).isInstanceOf(ClassifiedQuery.PlaylistUrl.class);
        assertThat(((ClassifiedQuery.PlaylistUrl) pl).playlistId()).isEqualTo("PL1234567890");

        var vip = QueryClassifier.classify(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890&t=45", config);
        assertThat(vip).isInstanceOf(ClassifiedQuery.VideoInPlaylist.class);
        var typed = (ClassifiedQuery.VideoInPlaylist) vip;
        assertThat(typed.videoUrl()).isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
        assertThat(typed.playlistId()).isEqualTo("PL1234567890");
    }

    @Test
    void rejectsMixPlaylistAndPrivateSystemPlaylists() {
        var mix = QueryClassifier.classify(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ&start_radio=1", config);
        assertThat(mix).isInstanceOf(ClassifiedQuery.MixVideoOnly.class);

        var liked = QueryClassifier.classify("https://www.youtube.com/playlist?list=LL", config);
        assertThat(liked).isInstanceOf(ClassifiedQuery.PrivateSystemPlaylist.class);

        var wl = QueryClassifier.classify("https://www.youtube.com/playlist?list=WL", config);
        assertThat(wl).isInstanceOf(ClassifiedQuery.PrivateSystemPlaylist.class);
    }

    @Test
    void classifiesExternalSourcesAndBlocksInternalHttpSsrf() {
        var sc = QueryClassifier.classify("https://soundcloud.com/artist/track", config);
        assertThat(sc).isInstanceOf(ClassifiedQuery.ExternalUrl.class);

        var httpDisabled = QueryClassifier.classify("https://example.com/song.mp3", config);
        assertThat(httpDisabled).isInstanceOf(ClassifiedQuery.RejectedUrl.class);

        assertThat(QueryClassifier.isBlockedInternalHost("127.0.0.1")).isTrue();
        assertThat(QueryClassifier.isBlockedInternalHost("192.168.1.10")).isTrue();
        assertThat(QueryClassifier.isBlockedInternalHost("10.0.0.1")).isTrue();
        assertThat(QueryClassifier.isBlockedInternalHost("169.254.169.254")).isTrue();
        assertThat(QueryClassifier.isBlockedInternalHost("localhost")).isTrue();
        assertThat(QueryClassifier.isBlockedInternalHost("cdn.example.com")).isFalse();
    }

    @Test
    void classifiesPlainTextAsNormalizedSearchQuery() {
        var s = QueryClassifier.classify("  Sơn   Tùng   MTP ", config);
        assertThat(s).isInstanceOf(ClassifiedQuery.SearchQuery.class);
        assertThat(((ClassifiedQuery.SearchQuery) s).normalizedQuery()).isEqualTo("sơn tùng mtp");
    }
}
