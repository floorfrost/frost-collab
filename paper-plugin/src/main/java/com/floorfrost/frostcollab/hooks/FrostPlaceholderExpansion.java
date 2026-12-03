package com.floorfrost.frostcollab.hooks;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * PlaceholderAPI expansion exposing %frost_tag%, %frost_tag_legacy%, %frost_preset%, %frost_active%, %frost_version%.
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
    public String onRequest(OfflinePlayer offlinePlayer, @NotNull String params) {
        if (offlinePlayer == null) {
            return "";
        }
        ResolvedStyle style = offlinePlayer instanceof Player online
            ? plugin.resolveEffectiveStyle(online)
            : plugin.resolveEffectiveStyle(offlinePlayer.getUniqueId(), offlinePlayer.getName());
        boolean active = style != null;
        return switch (params.toLowerCase()) {
            case "active" -> active ? "true" : "false";
            case "tag" -> active ? LEGACY_SECTION.serialize(style.combinedModernTag()) : "";
            case "tag_legacy" -> active ? LEGACY_AMPERSAND.serialize(style.combinedLegacyTag()) : "";
            case "preset" -> active ? style.primary().id() : "";
            case "extra_tag" -> (active && style.extra() != null) ? style.extra().id() : "";
            case "version" -> plugin.isVerifiedViaLauncher(offlinePlayer.getUniqueId())
                ? plugin.getVerifiedVersion(offlinePlayer.getUniqueId())
                : "";
            default -> null;
        };
    }
}
