package com.floorfrost.frostcollab.display;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import com.floorfrost.frostcollab.compat.ClientCompat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;

/**
 * Renders cross-version frosted particle helices and modern Java-only floating TextDisplay crowns.
 */
public final class FrostAnimationManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final FrostCollabPlugin plugin;
    private final ClientCompat compat;
    private final Map<UUID, TextDisplay> floatingDisplays = new ConcurrentHashMap<>();

    private BukkitTask animationTask;
    private long tickCounter = 0L;

    private boolean enabled;
    private int tickInterval;
    private boolean joinBurst;
    private boolean playJoinSound;
    private Sound joinSound;
    private boolean particlesEnabled;
    private Particle primaryParticle;
    private Particle secondaryParticle;
    private int perFrameCount;
    private double helixRadius;
    private boolean displayAuraEnabled;
    private double displayYOffset;
    private List<Component> displayFrames = List.of();

    public FrostAnimationManager(FrostCollabPlugin plugin, ClientCompat compat) {
        this.plugin = plugin;
        this.compat = compat;
        reload(plugin.getConfig());
    }

    public void reload(FileConfiguration config) {
        stop();

        this.enabled = config.getBoolean("animation.enabled", true);
        this.tickInterval = Math.max(2, config.getInt("animation.tick-interval", 4));
        this.joinBurst = config.getBoolean("animation.join-burst", true);
        this.playJoinSound = config.getBoolean("animation.play-join-sound", true);
        this.joinSound = resolveSound(config.getString("animation.join-sound", "minecraft:block.amethyst_block.chime"));

        this.particlesEnabled = config.getBoolean("animation.particles.enabled", true);
        this.primaryParticle = resolveParticle(config.getString("animation.particles.primary", "SNOWFLAKE"), Particle.SNOWFLAKE);
        this.secondaryParticle = resolveParticle(config.getString("animation.particles.secondary", "END_ROD"), Particle.END_ROD);
        this.perFrameCount = Math.max(1, Math.min(6, config.getInt("animation.particles.per-frame-count", 2)));
        this.helixRadius = Math.max(0.3, Math.min(1.8, config.getDouble("animation.particles.helix-radius", 0.72)));

        this.displayAuraEnabled = config.getBoolean("animation.display-aura.enabled", true);
        this.displayYOffset = config.getDouble("animation.display-aura.y-offset", 2.38);
        List<String> rawFrames = config.getStringList("animation.display-aura.frames");
        if (rawFrames.isEmpty()) {
            rawFrames = List.of(
                "<gradient:#38bdf8:#f0f9ff><bold>❄ FROST ❄</bold></gradient>",
                "<gradient:#bae6fd:#7dd3fc><bold>✦ FROST ✦</bold></gradient>"
            );
        }
        List<Component> parsed = new ArrayList<>(rawFrames.size());
        for (String frame : rawFrames) {
            parsed.add(MINI_MESSAGE.deserialize(frame));
        }
        this.displayFrames = List.copyOf(parsed);

        if (enabled) {
            start();
        }
    }

    public void start() {
        if (animationTask != null) {
            animationTask.cancel();
        }
        this.animationTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickFrame, tickInterval, tickInterval);
    }

    public void stop() {
        if (animationTask != null) {
            animationTask.cancel();
            animationTask = null;
        }
        clearAllDisplays();
    }

    public void playJoinBurst(Player player) {
        if (!enabled || player == null || !player.isOnline()) {
            return;
        }
        Location center = player.getLocation().add(0, 1.0, 0);
        World world = center.getWorld();
        if (world == null) {
            return;
        }

        if (joinBurst) {
            int points = 16;
            for (int i = 0; i < points; i++) {
                double angle = (2 * Math.PI * i) / points;
                double x = Math.cos(angle) * 0.9;
                double z = Math.sin(angle) * 0.9;
                world.spawnParticle(primaryParticle, center.clone().add(x, 0.25, z), 1, 0.04, 0.15, 0.04, 0.01);
            }
            world.spawnParticle(secondaryParticle, center, 10, 0.35, 0.45, 0.35, 0.03);
        }
        if (playJoinSound && joinSound != null) {
            world.playSound(center, joinSound, 0.65f, 1.35f);
        }
    }

    public void removePlayerEffects(UUID uuid) {
        TextDisplay display = floatingDisplays.remove(uuid);
        if (display != null && display.isValid()) {
            display.remove();
        }
    }

    public void clearAllDisplays() {
        for (TextDisplay display : floatingDisplays.values()) {
            if (display != null && display.isValid()) {
                display.remove();
            }
        }
        floatingDisplays.clear();
    }

    /**
     * Ensure newly joined modern Java viewers can see active Frost displays while Bedrock/<1.19.4 never receive them.
     */
    public void syncViewerVisibility(Player viewer) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        boolean canSeeDisplay = compat.supportsDisplayEntities(viewer);
        for (Map.Entry<UUID, TextDisplay> entry : floatingDisplays.entrySet()) {
            if (entry.getKey().equals(viewer.getUniqueId())) {
                continue;
            }
            TextDisplay display = entry.getValue();
            if (display == null || !display.isValid()) {
                continue;
            }
            if (canSeeDisplay) {
                viewer.showEntity(plugin, display);
            } else {
                viewer.hideEntity(plugin, display);
            }
        }
    }

    private void tickFrame() {
        tickCounter++;
        double angleA = (tickCounter * 0.38) % (2 * Math.PI);
        double angleB = angleA + Math.PI;
        double verticalOffset = 0.2 + ((tickCounter % 12) / 12.0) * 1.45;
        Component currentFrame = displayFrames.get((int) ((tickCounter / 3) % displayFrames.size()));

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            if (!plugin.isFrostPlayer(uuid) || player.getGameMode() == GameMode.SPECTATOR || player.isInvisible()) {
                removePlayerEffects(uuid);
                continue;
            }

            if (particlesEnabled) {
                Location base = player.getLocation();
                World world = base.getWorld();
                if (world != null) {
                    Location p1 = base.clone().add(Math.cos(angleA) * helixRadius, verticalOffset, Math.sin(angleA) * helixRadius);
                    Location p2 = base.clone().add(Math.cos(angleB) * helixRadius, 1.85 - verticalOffset, Math.sin(angleB) * helixRadius);
                    world.spawnParticle(primaryParticle, p1, perFrameCount, 0.03, 0.03, 0.03, 0.005);
                    world.spawnParticle(secondaryParticle, p2, 1, 0.02, 0.02, 0.02, 0.004);
                }
            }

            if (displayAuraEnabled) {
                updateFloatingDisplay(player, currentFrame);
            } else {
                removePlayerEffects(uuid);
            }
        }
    }

    private void updateFloatingDisplay(Player owner, Component frameText) {
        UUID uuid = owner.getUniqueId();
        Location target = owner.getLocation().add(0, displayYOffset, 0);
        TextDisplay display = floatingDisplays.get(uuid);

        if (display == null || !display.isValid() || !display.getWorld().equals(owner.getWorld())) {
            if (display != null && display.isValid()) {
                display.remove();
            }
            display = owner.getWorld().spawn(target, TextDisplay.class, spawned -> {
                spawned.setPersistent(false);
                spawned.setVisibleByDefault(false);
                spawned.setBillboard(Display.Billboard.CENTER);
                spawned.setShadowed(true);
                spawned.setSeeThrough(false);
                spawned.setTeleportDuration(Math.min(4, tickInterval));
                spawned.setBackgroundColor(Color.fromARGB(90, 12, 34, 62));
                spawned.text(frameText);
            });
            floatingDisplays.put(uuid, display);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (!viewer.getUniqueId().equals(uuid) && compat.supportsDisplayEntities(viewer)) {
                    viewer.showEntity(plugin, display);
                }
            }
            return;
        }

        display.text(frameText);
        display.teleport(target);
    }

    private static Particle resolveParticle(String name, Particle fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        try {
            return Particle.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static Sound resolveSound(String keyRaw) {
        if (keyRaw == null || keyRaw.isBlank()) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(keyRaw.trim().toLowerCase(Locale.ROOT));
        return key != null ? Registry.SOUNDS.get(key) : null;
    }
}
