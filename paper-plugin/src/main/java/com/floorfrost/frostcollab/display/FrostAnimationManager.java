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
 * Renders luminous frosted particle spirals, halo sparkles, and full-bright shining TextDisplay badges.
 */
public final class FrostAnimationManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final String DEFAULT_SHIMMER_TEMPLATE =
        "<#E0FBFF>{sparkle} <gradient:#0284C7:#7DD3FC:#FFFFFF:#BAE6FD:#0284C7:{phase}><bold>[Frost]</bold></gradient> <#E0FBFF>{sparkle}";
    private static final List<String> SPARKLE_GLYPHS = List.of("❄", "✦", "❄", "✧");
    private static final Color BADGE_BACKDROP = Color.fromARGB(135, 8, 34, 68);
    private static final Particle.DustOptions ICE_CYAN_DUST = new Particle.DustOptions(Color.fromRGB(56, 189, 248), 0.78f);
    private static final Particle.DustOptions FROST_WHITE_DUST = new Particle.DustOptions(Color.fromRGB(224, 248, 255), 0.72f);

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
    private Particle crownParticle;
    private boolean dustAuraEnabled;
    private int perFrameCount;
    private double helixRadius;
    private boolean displayAuraEnabled;
    private double displayYOffset;
    private int glowBrightness;
    private boolean showDisplayToSelf;
    private List<Component> displayFrames = List.of();

    public FrostAnimationManager(FrostCollabPlugin plugin, ClientCompat compat) {
        this.plugin = plugin;
        this.compat = compat;
        reload(plugin.getConfig());
    }

    public void reload(FileConfiguration config) {
        stop();

        this.enabled = config.getBoolean("animation.enabled", true);
        this.tickInterval = Math.max(2, config.getInt("animation.tick-interval", 2));
        this.joinBurst = config.getBoolean("animation.join-burst", true);
        this.playJoinSound = config.getBoolean("animation.play-join-sound", true);
        this.joinSound = resolveSound(config.getString("animation.join-sound", "minecraft:block.amethyst_block.chime"));

        this.particlesEnabled = config.getBoolean("animation.particles.enabled", true);
        this.primaryParticle = resolveParticle(config.getString("animation.particles.primary", "SNOWFLAKE"), Particle.SNOWFLAKE);
        this.secondaryParticle = resolveParticle(config.getString("animation.particles.secondary", "GLOW"), Particle.GLOW);
        this.crownParticle = resolveParticle(config.getString("animation.particles.crown-particle", "END_ROD"), Particle.END_ROD);
        this.dustAuraEnabled = config.getBoolean("animation.particles.dust-aura", true);
        this.perFrameCount = Math.max(1, Math.min(6, config.getInt("animation.particles.per-frame-count", 2)));
        this.helixRadius = Math.max(0.4, Math.min(1.8, config.getDouble("animation.particles.helix-radius", 0.78)));

        this.displayAuraEnabled = config.getBoolean("animation.display-aura.enabled", true);
        this.displayYOffset = config.getDouble("animation.display-aura.y-offset", 2.38);
        this.glowBrightness = Math.max(0, Math.min(15, config.getInt("animation.display-aura.glow-brightness", 15)));
        this.showDisplayToSelf = config.getBoolean("animation.display-aura.show-to-self", false);

        List<String> rawFrames = config.getStringList("animation.display-aura.frames");
        if (!rawFrames.isEmpty()) {
            List<Component> parsed = new ArrayList<>(rawFrames.size());
            for (String frame : rawFrames) {
                parsed.add(MINI_MESSAGE.deserialize(frame));
            }
            this.displayFrames = List.copyOf(parsed);
        } else {
            String template = config.getString("animation.display-aura.shimmer-template", DEFAULT_SHIMMER_TEMPLATE);
            if (template == null || template.isBlank()) {
                template = DEFAULT_SHIMMER_TEMPLATE;
            }
            int steps = Math.max(4, Math.min(48, config.getInt("animation.display-aura.shimmer-steps", 16)));
            this.displayFrames = buildShimmerFrames(template, steps);
        }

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
        Location base = player.getLocation();
        World world = base.getWorld();
        if (world == null) {
            return;
        }

        if (joinBurst) {
            int ringPoints = 20;
            for (int i = 0; i < ringPoints; i++) {
                double angle = (2.0 * Math.PI * i) / ringPoints;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                spawnConfiguredParticle(world, primaryParticle, base.clone().add(cos * 0.9, 0.28 + (i % 3) * 0.25, sin * 0.9), 1, 0.03, 0.12, 0.03, 0.01, ICE_CYAN_DUST);
                if (dustAuraEnabled && i % 2 == 0) {
                    world.spawnParticle(Particle.DUST, base.clone().add(cos * 1.25, 0.22, sin * 1.25), 1, 0.02, 0.04, 0.02, 0.0, i % 4 == 0 ? FROST_WHITE_DUST : ICE_CYAN_DUST);
                }
            }
            Location chest = base.clone().add(0, 1.15, 0);
            spawnConfiguredParticle(world, secondaryParticle, chest, 14, 0.42, 0.52, 0.42, 0.02, FROST_WHITE_DUST);
            spawnConfiguredParticle(world, crownParticle, chest.clone().add(0, 0.65, 0), 10, 0.28, 0.35, 0.28, 0.03, ICE_CYAN_DUST);
        }
        if (playJoinSound && joinSound != null) {
            Location center = base.clone().add(0, 1.0, 0);
            world.playSound(center, joinSound, 0.72f, 1.38f);
            world.playSound(center, joinSound, 0.45f, 1.75f);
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
     * Ensure newly joined modern Java viewers see active glowing Frost displays while Bedrock/<1.19.4 never receive them.
     */
    public void syncViewerVisibility(Player viewer) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        boolean canSeeDisplay = compat.supportsDisplayEntities(viewer);
        for (Map.Entry<UUID, TextDisplay> entry : floatingDisplays.entrySet()) {
            if (!showDisplayToSelf && entry.getKey().equals(viewer.getUniqueId())) {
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
        double angleA = (tickCounter * 0.26) % (2.0 * Math.PI);
        double angleB = angleA + Math.PI;
        double verticalWave = 0.22 + ((tickCounter % 18) / 18.0) * 1.65;
        Component currentFrame = displayFrames.get((int) (tickCounter % displayFrames.size()));

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            if (!plugin.isFrostPlayer(uuid) || player.getGameMode() == GameMode.SPECTATOR || player.isInvisible()) {
                removePlayerEffects(uuid);
                continue;
            }

            if (particlesEnabled) {
                renderPlayerAura(player, angleA, angleB, verticalWave);
            }

            if (displayAuraEnabled) {
                updateFloatingDisplay(player, currentFrame);
            } else {
                removePlayerEffects(uuid);
            }
        }
    }

    private void renderPlayerAura(Player player, double angleA, double angleB, double verticalWave) {
        Location base = player.getLocation();
        World world = base.getWorld();
        if (world == null) {
            return;
        }

        double cosA = Math.cos(angleA);
        double sinA = Math.sin(angleA);
        double cosB = Math.cos(angleB);
        double sinB = Math.sin(angleB);

        Location spiralA = base.clone().add(cosA * helixRadius, verticalWave, sinA * helixRadius);
        Location spiralB = base.clone().add(cosB * helixRadius, 2.02 - verticalWave, sinB * helixRadius);

        spawnConfiguredParticle(world, primaryParticle, spiralA, perFrameCount, 0.04, 0.04, 0.04, 0.004, ICE_CYAN_DUST);
        spawnConfiguredParticle(world, secondaryParticle, spiralB, 1, 0.03, 0.04, 0.03, 0.003, FROST_WHITE_DUST);

        if (dustAuraEnabled) {
            Particle.DustOptions dust = (tickCounter % 2 == 0) ? ICE_CYAN_DUST : FROST_WHITE_DUST;
            world.spawnParticle(Particle.DUST, spiralA, 1, 0.02, 0.02, 0.02, 0.0, dust);
            world.spawnParticle(Particle.DUST, spiralB, 1, 0.02, 0.02, 0.02, 0.0, dust == ICE_CYAN_DUST ? FROST_WHITE_DUST : ICE_CYAN_DUST);
        }

        // Orbiting crown sparkles gently haloing the glowing [Frost] badge
        if (tickCounter % 3 == 0) {
            double crownAngle = angleA * 1.4;
            double crownRadius = 0.42;
            Location haloPoint = base.clone().add(
                Math.cos(crownAngle) * crownRadius,
                displayYOffset - 0.14,
                Math.sin(crownAngle) * crownRadius
            );
            spawnConfiguredParticle(world, crownParticle, haloPoint, 1, 0.01, 0.01, 0.01, 0.002, FROST_WHITE_DUST);
        }
    }

    private void updateFloatingDisplay(Player owner, Component frameText) {
        UUID uuid = owner.getUniqueId();
        double yOffset = displayYOffset - (owner.isSneaking() ? 0.30 : 0.0);
        Location target = owner.getLocation().add(0, yOffset, 0);
        TextDisplay display = floatingDisplays.get(uuid);

        if (display == null || !display.isValid() || !display.getWorld().equals(owner.getWorld())) {
            if (display != null && display.isValid()) {
                display.remove();
            }
            display = owner.getWorld().spawn(target, TextDisplay.class, spawned -> {
                spawned.setPersistent(false);
                spawned.setVisibleByDefault(false);
                spawned.setBillboard(Display.Billboard.CENTER);
                spawned.setAlignment(TextDisplay.TextAlignment.CENTER);
                spawned.setShadowed(true);
                spawned.setSeeThrough(false);
                spawned.setBrightness(new Display.Brightness(glowBrightness, glowBrightness));
                spawned.setTeleportDuration(Math.min(3, tickInterval));
                spawned.setBackgroundColor(BADGE_BACKDROP);
                spawned.text(frameText);
            });
            floatingDisplays.put(uuid, display);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if ((showDisplayToSelf || !viewer.getUniqueId().equals(uuid)) && compat.supportsDisplayEntities(viewer)) {
                    viewer.showEntity(plugin, display);
                }
            }
            return;
        }

        display.text(frameText);
        display.teleport(target);
    }

    private static List<Component> buildShimmerFrames(String template, int steps) {
        List<Component> frames = new ArrayList<>(steps);
        int glyphBucketSize = Math.max(1, steps / SPARKLE_GLYPHS.size());
        for (int i = 0; i < steps; i++) {
            double phase = -1.0 + (2.0 * i / steps);
            String sparkle = SPARKLE_GLYPHS.get((i / glyphBucketSize) % SPARKLE_GLYPHS.size());
            String formatted = template
                .replace("{phase}", String.format(Locale.ROOT, "%.3f", phase))
                .replace("{sparkle}", sparkle);
            frames.add(MINI_MESSAGE.deserialize(formatted));
        }
        return List.copyOf(frames);
    }

    private static void spawnConfiguredParticle(
        World world,
        Particle particle,
        Location location,
        int count,
        double offsetX,
        double offsetY,
        double offsetZ,
        double extra,
        Particle.DustOptions dustFallback
    ) {
        if (particle == null) {
            return;
        }
        Class<?> dataType = particle.getDataType();
        if (dataType == Void.class) {
            world.spawnParticle(particle, location, count, offsetX, offsetY, offsetZ, extra);
        } else if (dataType == Particle.DustOptions.class) {
            world.spawnParticle(particle, location, count, offsetX, offsetY, offsetZ, 0.0, dustFallback);
        }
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
