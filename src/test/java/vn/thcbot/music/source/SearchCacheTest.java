package vn.thcbot.music.source;

import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import org.junit.jupiter.api.Test;
import vn.thcbot.config.ConfigLoader;
import vn.thcbot.config.MusicConfig;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SearchCacheTest {

    @Test
    void cachesSearchAndPlaylistAndTracksHitRate() {
        MusicConfig cfg = ConfigLoader.load(null, Path.of("config/application.yml"), Map.of("DISCORD_TOKEN", "dummy")).music();
        SearchCache cache = new SearchCache(cfg);

        assertThat(cache.getSearch("lofi")).isEmpty();
        AudioTrack track = mock(AudioTrack.class);
        AudioTrackInfo info = new AudioTrackInfo("Lofi Beat", "Artist", 120_000, "v1", false, "https://youtu.be/v1");
        when(track.getInfo()).thenReturn(info);
        when(track.getIdentifier()).thenReturn("v1");
        when(track.makeClone()).thenReturn(track);

        cache.putSearch("lofi", List.of(track));
        assertThat(cache.getSearch("lofi")).isPresent();
        assertThat(cache.getMetadata("v1")).isPresent();
        assertThat(cache.searchHits()).isEqualTo(1);
        assertThat(cache.searchMisses()).isEqualTo(1);
        assertThat(cache.searchHitRate()).isEqualTo(0.5);

        cache.putPlaylist("PL123", "Chill", List.of(track));
        assertThat(cache.getPlaylist("PL123")).isPresent();
        assertThat(cache.getPlaylist("PL123").get().name()).isEqualTo("Chill");
    }
}
