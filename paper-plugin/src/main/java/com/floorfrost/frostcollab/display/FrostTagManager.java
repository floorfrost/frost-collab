package com.floorfrost.frostcollab.display;

import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import java.util.ArrayList;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Manages styled player badges ([Frost], [Dark], [Pro], [Owner]) across Scoreboard nametags, Tab, Chat, and Join messages.
 */
public final class FrostTagManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final String TEAM_PREFIX = "fc_";
    private static final String LEGACY_TEAM_NAME = "00_frost";
    private static final String DEFAULT_JOIN_LAUNCHER_FORMAT =
        "<tag><yellow><player> joined the game</yellow> <gradient:#BAE6FD:#38BDF8>from Frost Launcher</gradient>";
    private static final String DEFAULT_JOIN_CUSTOM_FORMAT =
        "<tag><yellow><player> joined the game</yellow>";

    private boolean enabled;
    private boolean applyScoreboardNametag;
    private boolean applyTabListName;
    private boolean applyChatPrefix;
    private boolean joinMessageEnabled;
    private boolean customizeAlwaysActiveJoin;
    private boolean announceIfVerifiedLate;
    private String joinLauncherFormat;
    private String joinCustomFormat;

    public FrostTagManager(FileConfiguration config) {
        reload(config);
    }

    public void reload(FileConfiguration config) {
        this.enabled = config.getBoolean("tag.enabled", true);
        this.applyScoreboardNametag = config.getBoolean("tag.apply-scoreboard-nametag", true);
        this.applyTabListName = config.getBoolean("tag.apply-tab-list-name", true);
        this.applyChatPrefix = config.getBoolean("tag.apply-chat-prefix", true);

        this.joinMessageEnabled = config.getBoolean("join-message.enabled", true);
        this.customizeAlwaysActiveJoin = config.getBoolean("join-message.customize-always-active", true);
        this.announceIfVerifiedLate = config.getBoolean("join-message.announce-if-verified-late", false);

        String launcherRaw = config.getString("join-message.format", DEFAULT_JOIN_LAUNCHER_FORMAT);
        if (launcherRaw == null || launcherRaw.isBlank()) {
            launcherRaw = DEFAULT_JOIN_LAUNCHER_FORMAT;
        } else if (!launcherRaw.contains("<tag>")) {
            // Upgrade static v2 prefix templates cleanly to dynamic <tag> placeholder when migrating
            launcherRaw = launcherRaw.replaceFirst("^.*?\\[/bold></gradient>\\s*", "<tag>");
            if (!launcherRaw.contains("<tag>")) {
                launcherRaw = DEFAULT_JOIN_LAUNCHER_FORMAT;
            }
        }
        this.joinLauncherFormat = launcherRaw;

        String customRaw = config.getString("join-message.custom-tag-format", DEFAULT_JOIN_CUSTOM_FORMAT);
        this.joinCustomFormat = (customRaw == null || customRaw.isBlank()) ? DEFAULT_JOIN_CUSTOM_FORMAT : customRaw;
    }

    public boolean shouldApplyChatPrefix() {
        return enabled && applyChatPrefix;
    }

    public boolean shouldCustomizeLauncherJoin() {
        return joinMessageEnabled;
    }

    public boolean shouldCustomizeAlwaysActiveJoin() {
        return joinMessageEnabled && customizeAlwaysActiveJoin;
    }

    public boolean shouldAnnounceIfVerifiedLate() {
        return joinMessageEnabled && announceIfVerifiedLate;
    }

    public Component formatJoinMessage(
        String playerName,
        ResolvedStyle style,
        boolean verifiedByLauncher,
        String launcherVersion
    ) {
        String safePlayer = playerName == null ? "" : playerName;
        String safeVersion = launcherVersion == null ? "" : launcherVersion;
        Component tagComponent = style != null ? style.combinedModernTag() : Component.empty();
        String template = verifiedByLauncher ? joinLauncherFormat : joinCustomFormat;
        return MINI_MESSAGE.deserialize(
            template,
            Placeholder.component("tag", tagComponent),
            Placeholder.unparsed("player", safePlayer),
            Placeholder.unparsed("launcher_version", safeVersion)
        );
    }

    public void applyTag(Player player, ResolvedStyle style) {
        if (!enabled || player == null || !player.isOnline() || style == null) {
            return;
        }
        if (applyScoreboardNametag) {
            String targetTeamName = style.teamName();
            removeEntryFromManagedTeams(player.getName(), targetTeamName);
            Team team = getOrCreateTeam(targetTeamName, style);
            if (team != null && !team.hasEntry(player.getName())) {
                team.addEntry(player.getName());
            }
        }
        if (applyTabListName) {
            player.playerListName(style.combinedModernTag().append(Component.text(player.getName())));
        }
    }

    public void removeTag(Player player) {
        if (player == null) {
            return;
        }
        removeEntryFromManagedTeams(player.getName(), null);
        if (applyTabListName && player.isOnline()) {
            player.playerListName(null);
        }
    }

    public void cleanupTeams() {
        if (!Bukkit.isPrimaryThread()) {
            return;
        }
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team team : new ArrayList<>(scoreboard.getTeams())) {
            String name = team.getName();
            if (name.startsWith(TEAM_PREFIX) || LEGACY_TEAM_NAME.equals(name)) {
                for (String entry : new ArrayList<>(team.getEntries())) {
                    team.removeEntry(entry);
                }
            }
        }
    }

    private void removeEntryFromManagedTeams(String entryName, String keepTeamName) {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team team : scoreboard.getTeams()) {
            String name = team.getName();
            if (keepTeamName != null && keepTeamName.equals(name)) {
                continue;
            }
            if ((name.startsWith(TEAM_PREFIX) || LEGACY_TEAM_NAME.equals(name)) && team.hasEntry(entryName)) {
                team.removeEntry(entryName);
            }
        }
    }

    private Team getOrCreateTeam(String teamName, ResolvedStyle style) {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(teamName);
        if (team == null) {
            team = scoreboard.registerNewTeam(teamName);
        }
        team.prefix(style.combinedLegacyTag());
        team.color(style.primary().teamColor());
        return team;
    }
}
