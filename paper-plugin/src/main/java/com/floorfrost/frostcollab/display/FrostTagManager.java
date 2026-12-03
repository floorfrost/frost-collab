package com.floorfrost.frostcollab.display;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Manages [Frost] badges across Scoreboard nametags, Tab list, chat formatting, and Frost Launcher join messages.
 */
public final class FrostTagManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private static final String DEFAULT_MODERN_TAG =
        "<#E0FBFF>❄ <gradient:#FFFFFF:#7DD3FC:#38BDF8:#E0F2FE><bold>[Frost]</bold></gradient> ";
    private static final String DEFAULT_LEGACY_TAG = "&f&l[&b&lFrost&f&l]&r ";
    private static final String DEFAULT_JOIN_FORMAT =
        "<#E0FBFF>❄ <gradient:#FFFFFF:#7DD3FC:#38BDF8><bold>[Frost]</bold></gradient> "
            + "<yellow><player> joined the game</yellow> <gradient:#BAE6FD:#38BDF8>from Frost Launcher</gradient>";

    private boolean enabled;
    private boolean applyScoreboardNametag;
    private boolean applyTabListName;
    private boolean applyChatPrefix;
    private boolean joinMessageEnabled;
    private boolean announceIfVerifiedLate;
    private String teamName;
    private String joinMessageFormat;
    private Component modernTag;
    private Component legacySafeTag;

    public FrostTagManager(FileConfiguration config) {
        reload(config);
    }

    public void reload(FileConfiguration config) {
        this.enabled = config.getBoolean("tag.enabled", true);
        this.applyScoreboardNametag = config.getBoolean("tag.apply-scoreboard-nametag", true);
        this.applyTabListName = config.getBoolean("tag.apply-tab-list-name", true);
        this.applyChatPrefix = config.getBoolean("tag.apply-chat-prefix", true);
        this.teamName = config.getString("tag.team-name", "00_frost");

        String modernRaw = config.getString("tag.format-modern", DEFAULT_MODERN_TAG);
        String legacyRaw = config.getString("tag.format-legacy-safe", DEFAULT_LEGACY_TAG);
        this.modernTag = MINI_MESSAGE.deserialize(modernRaw == null || modernRaw.isBlank() ? DEFAULT_MODERN_TAG : modernRaw);
        this.legacySafeTag = LEGACY.deserialize(legacyRaw == null || legacyRaw.isBlank() ? DEFAULT_LEGACY_TAG : legacyRaw);

        this.joinMessageEnabled = config.getBoolean("join-message.enabled", true);
        this.announceIfVerifiedLate = config.getBoolean("join-message.announce-if-verified-late", false);
        String joinRaw = config.getString("join-message.format", DEFAULT_JOIN_FORMAT);
        this.joinMessageFormat = joinRaw == null || joinRaw.isBlank() ? DEFAULT_JOIN_FORMAT : joinRaw;
    }

    public Component getModernTag() {
        return modernTag;
    }

    public Component getLegacySafeTag() {
        return legacySafeTag;
    }

    public boolean shouldApplyChatPrefix() {
        return enabled && applyChatPrefix;
    }

    public boolean shouldCustomizeJoinMessage() {
        return joinMessageEnabled;
    }

    public boolean shouldAnnounceIfVerifiedLate() {
        return joinMessageEnabled && announceIfVerifiedLate;
    }

    public Component formatJoinMessage(String playerName, String launcherVersion) {
        String safePlayer = playerName == null ? "" : playerName;
        String safeVersion = launcherVersion == null ? "" : launcherVersion;
        return MINI_MESSAGE.deserialize(
            joinMessageFormat,
            Placeholder.unparsed("player", safePlayer),
            Placeholder.unparsed("launcher_version", safeVersion)
        );
    }

    public void applyTag(Player player) {
        if (!enabled || player == null || !player.isOnline()) {
            return;
        }
        if (applyScoreboardNametag) {
            Team team = getOrCreateTeam();
            if (team != null && !team.hasEntry(player.getName())) {
                team.addEntry(player.getName());
            }
        }
        if (applyTabListName) {
            player.playerListName(modernTag.append(Component.text(player.getName())));
        }
    }

    public void removeTag(Player player) {
        if (player == null) {
            return;
        }
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(teamName);
        if (team != null && team.hasEntry(player.getName())) {
            team.removeEntry(player.getName());
        }
        if (applyTabListName && player.isOnline()) {
            player.playerListName(null);
        }
    }

    public void cleanupTeam() {
        if (!Bukkit.isPrimaryThread()) {
            return;
        }
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(teamName);
        if (team != null) {
            for (String entry : copyEntries(team.getEntries())) {
                team.removeEntry(entry);
            }
        }
    }

    private Team getOrCreateTeam() {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(teamName);
        if (team == null) {
            team = scoreboard.registerNewTeam(teamName);
        }
        team.prefix(legacySafeTag);
        team.color(NamedTextColor.AQUA);
        return team;
    }

    private static List<String> copyEntries(Set<String> entries) {
        return new ArrayList<>(entries);
    }
}
