package com.floorfrost.frostcollab.display;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import com.floorfrost.frostcollab.compat.ClientCompat;
import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import com.floorfrost.frostcollab.style.TagPreset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;

/**
 * Renders preset-themed particle spirals, halo sparkles, and glowing shining TextDisplay badges.
 */
public final class FrostAnimationManager {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final double DUAL_BADGE_EXTRA_Y_OFFSET = 0.24;

    private record ActiveDisplay(TextDisplay entity, String styleKey) {}

    private final FrostCollabPlugin plugin;
    private final ClientCompat compat;
    private final Map<UUID, ActiveDisplay> floatingDisplays = new ConcurrentHashMap<>();
    private final Map<String, List<Component>> shimmerFrameCache = new ConcurrentHashMap<>();

    private BukkitTask animationTask;
    private long tickCounter = 0L;

    private boolean enabled;
    private int tickInterval;
    private boolean joinBurst;
    private boolean playJoinSound;
    private Sound joinSound;
    private boolean particlesEnabled;
    private boolean dustAuraEnabled;
    private int perFrameCount;
    private double helixRadius;
    private boolean displayAuraEnabled;
    private double displayYOffset;
    private int glowBrightness;
    private int shimmerSteps;
    private boolean showDisplayToSelf;

    public FrostAnimationManager(FrostCollabPlugin plugin, ClientCompat compat) {
        this.plugin = plugin;
        this.compat = compat;
        reload(plugin.getConfig());
    }

    public void reload(FileConfiguration config) {
        stop();
        shimmerFrameCache.clear();

        this.enabled = config.getBoolean("animation.enabled", true);
        this.tickInterval = Math.max(2, config.getInt("animation.tick-interval", 2));
        this.joinBurst = config.getBoolean("animation.join-burst", true);
        this.playJoinSound = config.getBoolean("animation.play-join-sound", true);
        this.joinSound = resolveSound(config.getString("animation.join-sound", "minecraft:block.amethyst_block.chime"));

        this.particlesEnabled = config.getBoolean("animation.particles.enabled", true);
        this.dustAuraEnabled = config.getBoolean("animation.particles.dust-aura", true);
        this.perFrameCount = Math.max(1, Math.min(6, config.getInt("animation.particles.per-frame-count", 2)));
        this.helixRadius = Math.max(0.4, Math.min(1.8, config.getDouble("animation.particles.helix-radius", 0.78)));

        this.displayAuraEnabled = config.getBoolean("animation.display-aura.enabled", true);
        this.displayYOffset = config.getDouble("animation.display-aura.y-offset", 2.38);
        this.glowBrightness = Math.max(0, Math.min(15, config.getInt("animation.display-aura.glow-brightness", 15)));
        this.shimmerSteps = Math.max(6, Math.min(48, config.getInt("animation.display-aura.shimmer-steps", 16)));
        this.showDisplayToSelf = config.getBoolean("animation.display-aura.show-to-self", false);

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

    public void playJoinBurst(Player player, ResolvedStyle style) {
        if (!enabled || player == null || !player.isOnline() || style == null) {
            return;
        }
        if (plugin.isEffectsPausedFor(player)) {
            return;
        }
        Location base = player.getLocation();
        World world = base.getWorld();
        if (world == null) {
            return;
        }

        TagPreset primary = style.primary();
        if (joinBurst) {
            int ringPoints = 20;
            for (int i = 0; i < ringPoints; i++) {
                double angle = (2.0 * Math.PI * i) / ringPoints;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                spawnConfiguredParticle(
                    world,
                    primary.primaryParticle(),
                    base.clone().add(cos * 0.9, 0.28 + (i % 3) * 0.25, sin * 0.9),
                    1,
                    0.03,
                    0.12,
                    0.03,
                    0.01,
                    primary.dustPrimary()
                );
                if (dustAuraEnabled && i % 2 == 0) {
                    Particle.DustOptions ringDust = (i % 4 == 0) ? primary.dustSecondary() : primary.dustPrimary();
                    world.spawnParticle(Particle.DUST, base.clone().add(cos * 1.25, 0.22, sin * 1.25), 1, 0.02, 0.04, 0.02, 0.0, ringDust);
                }
            }
            Location chest = base.clone().add(0, 1.15, 0);
            spawnConfiguredParticle(world, primary.secondaryParticle(), chest, 14, 0.42, 0.52, 0.42, 0.02, primary.dustSecondary());
            spawnConfiguredParticle(world, primary.crownParticle(), chest.clone().add(0, 0.65, 0), 10, 0.28, 0.35, 0.28, 0.03, primary.dustPrimary());
        }
        if (playJoinSound && joinSound != null) {
            Location center = base.clone().add(0, 1.0, 0);
            world.playSound(center, joinSound, 0.72f, 1.38f);
            world.playSound(center, joinSound, 0.45f, 1.75f);
        }
    }

    public void removePlayerEffects(UUID uuid) {
        ActiveDisplay active = floatingDisplays.remove(uuid);
        if (active != null && active.entity() != null && active.entity().isValid()) {
            active.entity().remove();
        }
    }

    public void clearAllDisplays() {
        for (ActiveDisplay active : floatingDisplays.values()) {
            if (active != null && active.entity() != null && active.entity().isValid()) {
                active.entity().remove();
            }
        }
        floatingDisplays.clear();
    }

    /**
     * Ensure modern Java viewers see active glowing badges while Bedrock/<1.19.4 clients never receive them.
     */
    public void syncViewerVisibility(Player viewer) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        boolean canSeeDisplay = compat.supportsDisplayEntities(viewer);
        for (Map.Entry<UUID, ActiveDisplay> entry : floatingDisplays.entrySet()) {
            if (!showDisplayToSelf && entry.getKey().equals(viewer.getUniqueId())) {
                continue;
            }
            TextDisplay display = entry.getValue().entity();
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
        int frameIndex = (int) (tickCounter % shimmerSteps);

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            ResolvedStyle style = plugin.resolveEffectiveStyle(player);
            if (style == null
                || plugin.isEffectsPausedFor(player)
                || player.getGameMode() == GameMode.SPECTATOR
                || player.isInvisible()) {
                removePlayerEffects(uuid);
                continue;
            }

            if (particlesEnabled) {
                renderPlayerAura(player, style, angleA, angleB, verticalWave);
            }

            if (displayAuraEnabled && style.hasOverhead()) {
                List<Component> frames = getFramesForStyle(style);
                if (!frames.isEmpty()) {
                    Component currentFrame = frames.get(frameIndex % frames.size());
                    updateFloatingDisplay(player, style, currentFrame);
                } else {
                    removePlayerEffects(uuid);
                }
            } else {
                removePlayerEffects(uuid);
            }
        }
    }

    private void renderPlayerAura(Player player, ResolvedStyle style, double angleA, double angleB, double verticalWave) {
        Location base = player.getLocation();
        World world = base.getWorld();
        if (world == null) {
            return;
        }

        TagPreset primary = style.primary();
        double cosA = Math.cos(angleA);
        double sinA = Math.sin(angleA);
        double cosB = Math.cos(angleB);
        double sinB = Math.sin(angleB);

        Location spiralA = base.clone().add(cosA * helixRadius, verticalWave, sinA * helixRadius);
        Location spiralB = base.clone().add(cosB * helixRadius, 2.02 - verticalWave, sinB * helixRadius);

        spawnConfiguredParticle(world, primary.primaryParticle(), spiralA, perFrameCount, 0.04, 0.04, 0.04, 0.004, primary.dustPrimary());
        spawnConfiguredParticle(world, primary.secondaryParticle(), spiralB, 1, 0.03, 0.04, 0.03, 0.003, primary.dustSecondary());

        if (dustAuraEnabled) {
            Particle.DustOptions dustA = (tickCounter % 2 == 0) ? primary.dustPrimary() : primary.dustSecondary();
            Particle.DustOptions dustB = (dustA == primary.dustPrimary()) ? primary.dustSecondary() : primary.dustPrimary();
            world.spawnParticle(Particle.DUST, spiralA, 1, 0.02, 0.02, 0.02, 0.0, dustA);
            world.spawnParticle(Particle.DUST, spiralB, 1, 0.02, 0.02, 0.02, 0.0, dustB);
        }

        // Halo sparkle orbiting around the overhead glowing badge
        if (tickCounter % 3 == 0) {
            double crownAngle = angleA * 1.4;
            double crownRadius = 0.42;
            double haloHeight = displayYOffset + (style.hasStackedOverhead() ? DUAL_BADGE_EXTRA_Y_OFFSET : 0.0) - 0.14;
            Location haloPoint = base.clone().add(
                Math.cos(crownAngle) * crownRadius,
                haloHeight,
                Math.sin(crownAngle) * crownRadius
            );
            spawnConfiguredParticle(world, primary.crownParticle(), haloPoint, 1, 0.01, 0.01, 0.01, 0.002, primary.dustPrimary());
            if (dustAuraEnabled) {
                world.spawnParticle(Particle.DUST, haloPoint, 1, 0.01, 0.01, 0.01, 0.0, primary.dustPrimary());
            }
        }
    }

    private void updateFloatingDisplay(Player owner, ResolvedStyle style, Component frameText) {
        UUID uuid = owner.getUniqueId();
        double baseY = displayYOffset + (style.hasStackedOverhead() ? DUAL_BADGE_EXTRA_Y_OFFSET : 0.0) - (owner.isSneaking() ? 0.30 : 0.0);
        Location target = owner.getLocation().add(0, baseY, 0);
        ActiveDisplay active = floatingDisplays.get(uuid);
        TextDisplay display = active != null ? active.entity() : null;
        boolean styleChanged = active != null && !style.teamKey().equals(active.styleKey());

        if (display == null || !display.isValid() || !display.getWorld().equals(owner.getWorld()) || styleChanged) {
            if (display != null && display.isValid()) {
                display.remove();
            }
            TagPreset backdropPreset = style.overheadBackdropPreset();
            Color backdrop = backdropPreset != null ? backdropPreset.backdropColor() : style.primary().backdropColor();
            TextDisplay spawnedDisplay = owner.getWorld().spawn(target, TextDisplay.class, spawned -> {
                spawned.setPersistent(false);
                spawned.setVisibleByDefault(false);
                spawned.setBillboard(Display.Billboard.CENTER);
                spawned.setAlignment(TextDisplay.TextAlignment.CENTER);
                spawned.setShadowed(true);
                spawned.setSeeThrough(false);
                spawned.setBrightness(new Display.Brightness(glowBrightness, glowBrightness));
                spawned.setTeleportDuration(Math.min(3, tickInterval));
                spawned.setBackgroundColor(backdrop);
                spawned.text(frameText);
            });
            floatingDisplays.put(uuid, new ActiveDisplay(spawnedDisplay, style.teamKey()));
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if ((showDisplayToSelf || !viewer.getUniqueId().equals(uuid)) && compat.supportsDisplayEntities(viewer)) {
                    viewer.showEntity(plugin, spawnedDisplay);
                }
            }
            return;
        }

        display.text(frameText);
        display.teleport(target);
    }

    private List<Component> getFramesForStyle(ResolvedStyle style) {
        return shimmerFrameCache.computeIfAbsent(style.teamKey(), ignored -> buildShimmerFrames(style, shimmerSteps));
    }

    private static List<Component> buildShimmerFrames(ResolvedStyle style, int steps) {
        List<TagPreset> overhead = style.overheadPresets();
        if (overhead.isEmpty()) {
            return List.of();
        }
        List<Component> frames = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) {
            double phase = -1.0 + (2.0 * i / steps);
            StringBuilder markup = new StringBuilder();
            for (int j = 0; j < overhead.size(); j++) {
                if (j > 0) {
                    markup.append('\n');
                }
                double linePhase = (j % 2 == 0) ? phase : -phase;
                markup.append(overhead.get(j).formatShimmerLine(linePhase, i, steps));
            }
            frames.add(MINI_MESSAGE.deserialize(markup.toString()));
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

    private static Sound resolveSound(String keyRaw) {
        if (keyRaw == null || keyRaw.isBlank()) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(keyRaw.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).get(key);
    }
}
