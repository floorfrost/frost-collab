package com.floorfrost.frostcollab.hooks;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

/**
 * PlaceholderAPI expansion exposing %frost_tag%, %frost_tag_legacy%, %frost_active%, and %frost_version%.
 */
public final class FrostPlaceholderExpansion extends PlaceholderExpansion {
    private static final LegacyComponentSerializer LEGACY_AMPERSAND = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer LEGACY_SECTION = LegacyComponentSerializer.legacySection();

    private final FrostCollabPlugin plugin;

    public FrostPlaceholderExpansion(FrostCollabPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "frost";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Floor Frost Creations";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) {
            return "";
        }
        boolean active = plugin.isFrostPlayer(player.getUniqueId());
        return switch (params.toLowerCase()) {
            case "active" -> active ? "true" : "false";
            case "tag" -> active ? LEGACY_SECTION.serialize(plugin.getTagManager().getModernTag()) : "";
            case "tag_legacy" -> active ? LEGACY_AMPERSAND.serialize(plugin.getTagManager().getLegacySafeTag()) : "";
            case "version" -> active ? plugin.getVerifiedVersion(player.getUniqueId()) : "";
            default -> null;
        };
    }
}
