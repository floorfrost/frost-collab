package com.floorfrost.frostcollab.display;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Manages [Frost] badges across Scoreboard nametags, Tab list, and chat formatting.
 */
public final class FrostTagManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private boolean enabled;
    private boolean applyScoreboardNametag;
    private boolean applyTabListName;
    private boolean applyChatPrefix;
    private String teamName;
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

        String modernRaw = config.getString("tag.format-modern", "<gradient:#7dd3fc:#e0f2fe><bold>[❄ Frost]</bold></gradient> ");
        String legacyRaw = config.getString("tag.format-legacy-safe", "&b&l[Frost]&r ");
        this.modernTag = MINI_MESSAGE.deserialize(modernRaw == null ? "" : modernRaw);
        this.legacySafeTag = LEGACY.deserialize(legacyRaw == null ? "" : legacyRaw);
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
            for (String entry : SetCopy.copy(team.getEntries())) {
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

    private static final class SetCopy {
        static java.util.List<String> copy(java.util.Set<String> entries) {
            return new java.util.ArrayList<>(entries);
        }
    }
}
