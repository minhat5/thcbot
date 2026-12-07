package vn.thcbot.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.thcbot.config.GuildSettings;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PersistenceRepositoriesTest {

    @Test
    void guildSettingsAndModerationLogPersistAndMigrateCleanly(@TempDir Path tmpDir) {
        Path dbFile = tmpDir.resolve("test.db");
        try (Database db = new Database(dbFile.toString())) {
            GuildSettingsRepository settingsRepo = new GuildSettingsRepository(db);
            long gid = 999L;

            GuildSettings initial = settingsRepo.get(gid);
            assertThat(initial.guildId()).isEqualTo(gid);
            assertThat(initial.strictMode()).isFalse();

            settingsRepo.updateDjRole(gid, 111L);
            settingsRepo.updateDefaultVolume(gid, 80);
            settingsRepo.updateModLogChannel(gid, 444L);
            settingsRepo.updateBanNotifyChannel(gid, 555L);
            settingsRepo.updateStrictMode(gid, true);
            settingsRepo.addWhitelist(gid, GuildSettingsRepository.WhitelistType.ROLE, 222L);
            settingsRepo.addWhitelist(gid, GuildSettingsRepository.WhitelistType.CHANNEL, 333L);
            settingsRepo.setDomainRule(gid, "safe.vn", GuildSettingsRepository.DomainListType.ALLOW, 1L);
            settingsRepo.setDomainRule(gid, "bad.ru", GuildSettingsRepository.DomainListType.BLOCK, 1L);

            GuildSettings updated = settingsRepo.get(gid);
            assertThat(updated.djRoleId()).hasValue(111L);
            assertThat(updated.defaultVolume()).hasValue(80);
            assertThat(updated.modLogChannelId()).hasValue(444L);
            assertThat(updated.banNotifyChannelId()).hasValue(555L);
            assertThat(updated.strictMode()).isTrue();
            assertThat(updated.whitelistRoleIds()).containsExactly(222L);
            assertThat(updated.ignoredChannelIds()).containsExactly(333L);
            assertThat(updated.allowedDomains()).containsExactly("safe.vn");
            assertThat(updated.blockedDomains()).containsExactly("bad.ru");

            ModerationLogRepository logRepo = new ModerationLogRepository(db);
            Instant now = Instant.now();
            logRepo.insert(new ModerationLogRepository.Entry(
                    gid, 50L, 60L, "blocklist-domain", 100, "SCAM", "delete+timeout",
                    "bad.ru", "hxxps://bad[.]ru", now));
            logRepo.insert(new ModerationLogRepository.Entry(
                    gid, 51L, 60L, "invite-link", 35, "SUSPICIOUS", "log",
                    "discord.gg", "discord[.]gg/abc", now.minus(40, ChronoUnit.DAYS)));

            var stats = logRepo.countLast24Hours(gid);
            assertThat(stats.scam()).isEqualTo(1);
            assertThat(stats.suspicious()).isZero();

            int pruned = logRepo.pruneOlderThan(now.minus(30, ChronoUnit.DAYS));
            assertThat(pruned).isEqualTo(1);
        }
    }
}
