package com.floorfrost.frostcollab.compat;

import com.viaversion.viaversion.api.Via;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.floodgate.api.FloodgateApi;

/**
 * Isolated compatibility checks for GeyserMC/Floodgate Bedrock players and ViaVersion/ViaBackwards protocols.
 */
public final class ClientCompat {
    private static final int PROTOCOL_1_19_4 = 762;
    private static final int PROTOCOL_1_17 = 755;

    private final boolean floodgateInstalled;
    private final boolean viaInstalled;

    public ClientCompat() {
        var pm = Bukkit.getPluginManager();
        this.floodgateInstalled = pm.getPlugin("floodgate") != null;
        this.viaInstalled = pm.getPlugin("ViaVersion") != null;
    }

    public boolean isFloodgateInstalled() {
        return floodgateInstalled;
    }

    public boolean isViaInstalled() {
        return viaInstalled;
    }

    /**
     * Detect Bedrock players via Floodgate API or Floodgate's zero-MSB UUID fallback.
     */
    public boolean isBedrockPlayer(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        if (floodgateInstalled) {
            try {
                if (FloodgateHook.isFloodgatePlayer(uuid)) {
                    return true;
                }
            } catch (Throwable ignored) {
                // Fall back to UUID heuristic if plugin state changes mid-reload.
            }
        }
        return uuid.getMostSignificantBits() == 0L;
    }

    /**
     * Return client protocol version via ViaVersion, or -1 if native Paper 1.21.11+ (26.x) / ViaVersion absent.
     */
    public int getProtocolVersion(UUID uuid) {
        if (!viaInstalled || uuid == null) {
            return -1;
        }
        try {
            return ViaHook.getPlayerVersion(uuid);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * Display entities (TextDisplay/ItemDisplay) require Java 1.19.4+ and must stay hidden from Bedrock & legacy Java.
     */
    public boolean supportsDisplayEntities(Player viewer) {
        if (viewer == null || isBedrockPlayer(viewer.getUniqueId())) {
            return false;
        }
        int protocol = getProtocolVersion(viewer.getUniqueId());
        return protocol < 0 || protocol >= PROTOCOL_1_19_4;
    }

    /**
     * Check whether viewer natively understands modern SNOWFLAKE particles without legacy downsampling.
     */
    public boolean supportsSnowflakeParticles(Player viewer) {
        if (viewer == null) {
            return false;
        }
        if (isBedrockPlayer(viewer.getUniqueId())) {
            return true;
        }
        int protocol = getProtocolVersion(viewer.getUniqueId());
        return protocol < 0 || protocol >= PROTOCOL_1_17;
    }

    private static final class FloodgateHook {
        static boolean isFloodgatePlayer(UUID uuid) {
            return FloodgateApi.getInstance().isFloodgatePlayer(uuid);
        }
    }

    private static final class ViaHook {
        static int getPlayerVersion(UUID uuid) {
            return Via.getAPI().getPlayerVersion(uuid);
        }
    }
}
