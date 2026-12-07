package vn.thcbot.listener;

import net.dv8tion.jda.api.events.guild.voice.GuildVoiceUpdateEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import vn.thcbot.music.MusicService;

/**
 * Thin JDA listener forwarding voice state changes to {@link MusicService}.
 */
public final class VoiceStateListener extends ListenerAdapter {
    private final MusicService musicService;

    public VoiceStateListener(MusicService musicService) {
        this.musicService = musicService;
    }

    @Override
    public void onGuildVoiceUpdate(GuildVoiceUpdateEvent event) {
        musicService.handleVoiceStateUpdate(
                event.getGuild(),
                event.getMember(),
                event.getChannelLeft(),
                event.getChannelJoined()
        );
    }
}
