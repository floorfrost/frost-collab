package com.floorfrost.frostcollab;

import com.floorfrost.frostcollab.commands.FrostCollabCommand;
import com.floorfrost.frostcollab.compat.ClientCompat;
import com.floorfrost.frostcollab.display.FrostAnimationManager;
import com.floorfrost.frostcollab.display.FrostTagManager;
import com.floorfrost.frostcollab.hooks.AuthMeReflectionHook;
import com.floorfrost.frostcollab.hooks.FrostPlaceholderExpansion;
import com.floorfrost.frostcollab.listeners.PlayerLifecycleListener;
import com.floorfrost.frostcollab.verify.VerifyClient;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Main entrypoint for FrostCollab on Paper 26.1 - 26.3 (ViaBackwards + GeyserMC + offline-mode safe).
 */
public final class FrostCollabPlugin extends JavaPlugin {
    private static final int CURRENT_CONFIG_VERSION = 2;
    private static final long PRE_LOGIN_CACHE_TTL_MS = 30_000L;

    private record CachedVerification(VerifyClient.VerifyResult result, long expiresAtMs) {}

    private final Set<UUID> verifiedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> testOverridePlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> verifiedVersions = new ConcurrentHashMap<>();
    private final Map<String, CachedVerification> preLoginCache = new ConcurrentHashMap<>();

    private VerifyClient verifyClient;
    private ClientCompat compat;
    private FrostTagManager tagManager;
    private FrostAnimationManager animationManager;
    private BukkitTask recheckTask;
    private boolean authHookRegistered;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateLegacyConfigIfNeeded();

        this.compat = new ClientCompat();
        this.verifyClient = new VerifyClient(
            getLogger(),
            getConfig().getString("verify-api.url", ""),
            getConfig().getString("verify-api.server-api-key", ""),
            getConfig().getString("verify-api.ip-hash-salt", ""),
            getConfig().getBoolean("verify-api.send-ip-hash-only", true),
            getConfig().getInt("verify-api.timeout-ms", 3500)
        );
        this.tagManager = new FrostTagManager(getConfig());
        this.animationManager = new FrostAnimationManager(this, compat);

        Bukkit.getPluginManager().registerEvents(new PlayerLifecycleListener(this), this);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new FrostPlaceholderExpansion(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%frost_tag%).");
        }

        if (getConfig().getBoolean("offline-security.require-auth-plugin-login", false)) {
            this.authHookRegistered = AuthMeReflectionHook.tryRegister(this);
            if (authHookRegistered) {
                getLogger().info("AuthMe login gate enabled for Frost verification.");
            }
        }

        PluginCommand cmd = getCommand("frostcollab");
        if (cmd != null) {
            FrostCollabCommand executor = new FrostCollabCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        scheduleRecheckTask();
        if (!verifyClient.isConfigured()) {
            getLogger().warning("verify-api.url is not configured; use /frostcollab test <player> to preview locally.");
        }
    }

    @Override
    public void onDisable() {
        if (recheckTask != null) {
            recheckTask.cancel();
            recheckTask = null;
        }
        if (animationManager != null) {
            animationManager.stop();
        }
        if (tagManager != null) {
            tagManager.cleanupTeam();
        }
        verifiedPlayers.clear();
        testOverridePlayers.clear();
        verifiedVersions.clear();
        preLoginCache.clear();
    }

    public void reloadPluginConfig() {
        reloadConfig();
        migrateLegacyConfigIfNeeded();
        verifyClient.configure(
            getConfig().getString("verify-api.url", ""),
            getConfig().getString("verify-api.server-api-key", ""),
            getConfig().getString("verify-api.ip-hash-salt", ""),
            getConfig().getBoolean("verify-api.send-ip-hash-only", true),
            getConfig().getInt("verify-api.timeout-ms", 3500)
        );
        tagManager.reload(getConfig());
        animationManager.reload(getConfig());
        scheduleRecheckTask();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isFrostPlayer(player.getUniqueId())) {
                tagManager.applyTag(player);
            } else {
                tagManager.removeTag(player);
            }
            animationManager.syncViewerVisibility(player);
        }
    }

    public boolean shouldWaitForAuthPlugin() {
        return authHookRegistered && getConfig().getBoolean("offline-security.require-auth-plugin-login", false);
    }

    /**
     * Perform a bounded check on AsyncPlayerPreLoginEvent so PlayerJoinEvent can swap the join message synchronously.
     */
    public void preLoginVerifySync(String username, UUID uuid, InetAddress address) {
        if (username == null || username.isBlank() || address == null) {
            return;
        }
        if (shouldWaitForAuthPlugin() || !verifyClient.isConfigured()) {
            return;
        }
        if (uuid != null && getConfig().getBoolean("offline-security.skip-floodgate-bedrock", true) && compat.isBedrockPlayer(uuid)) {
            return;
        }

        int waitMs = Math.max(250, Math.min(3000, getConfig().getInt("verify-api.pre-login-timeout-ms", 1800)));
        try {
            VerifyClient.VerifyResult result = verifyClient
                .verifyAsync(username, new InetSocketAddress(address, 0))
                .get(waitMs, TimeUnit.MILLISECONDS);
            if (!result.verified()) {
                return;
            }
            pruneExpiredPreLoginCache();
            CachedVerification cached = new CachedVerification(result, System.currentTimeMillis() + PRE_LOGIN_CACHE_TTL_MS);
            if (uuid != null) {
                preLoginCache.put("uuid:" + uuid, cached);
            }
            String addrKey = buildAddressCacheKey(username, address);
            if (!addrKey.isEmpty()) {
                preLoginCache.put(addrKey, cached);
            }
        } catch (Exception ignored) {
            // Fall back to async post-join verification without delaying login.
        }
    }

    public VerifyClient.VerifyResult consumePreLoginVerification(Player player) {
        if (player == null) {
            return VerifyClient.VerifyResult.UNVERIFIED;
        }
        long now = System.currentTimeMillis();
        CachedVerification byUuid = preLoginCache.remove("uuid:" + player.getUniqueId());
        InetSocketAddress socket = player.getAddress();
        String addrKey = socket != null ? buildAddressCacheKey(player.getName(), socket.getAddress()) : "";
        CachedVerification byAddr = !addrKey.isEmpty() ? preLoginCache.remove(addrKey) : null;

        CachedVerification chosen = (byUuid != null && byUuid.expiresAtMs() >= now) ? byUuid : byAddr;
        if (chosen != null && chosen.expiresAtMs() >= now && chosen.result().verified()) {
            return chosen.result();
        }
        return VerifyClient.VerifyResult.UNVERIFIED;
    }

    public boolean activateVerifiedPlayer(Player player, String launcherVersion, boolean playBurstIfNew) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        boolean newlyVerified = verifiedPlayers.add(uuid);
        if (launcherVersion != null && !launcherVersion.isEmpty()) {
            verifiedVersions.put(uuid, launcherVersion);
        }
        tagManager.applyTag(player);
        if (playBurstIfNew && newlyVerified) {
            animationManager.playJoinBurst(player);
        }
        return newlyVerified;
    }

    public void verifyAndActivateAsync(Player player) {
        verifyAndActivateAsync(player, false);
    }

    public void verifyAndActivateAsync(Player player, boolean fromJoinFallback) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (getConfig().getBoolean("offline-security.skip-floodgate-bedrock", true) && compat.isBedrockPlayer(uuid)) {
            return;
        }
        InetSocketAddress address = player.getAddress();
        String username = player.getName();

        verifyClient.verifyAsync(username, address).thenAccept(result ->
            Bukkit.getScheduler().runTask(this, () -> {
                if (!player.isOnline()) {
                    return;
                }
                if (result.verified()) {
                    boolean newlyVerified = activateVerifiedPlayer(player, result.launcherVersion(), true);
                    if (fromJoinFallback && newlyVerified && tagManager.shouldAnnounceIfVerifiedLate()) {
                        Component msg = tagManager.formatJoinMessage(player.getName(), result.launcherVersion());
                        Bukkit.broadcast(msg);
                    }
                } else {
                    verifiedPlayers.remove(uuid);
                    verifiedVersions.remove(uuid);
                    if (!testOverridePlayers.contains(uuid)) {
                        tagManager.removeTag(player);
                        animationManager.removePlayerEffects(uuid);
                    }
                }
            })
        );
    }

    public boolean toggleTestOverride(Player player) {
        UUID uuid = player.getUniqueId();
        if (testOverridePlayers.remove(uuid)) {
            if (!verifiedPlayers.contains(uuid)) {
                tagManager.removeTag(player);
                animationManager.removePlayerEffects(uuid);
            }
            return false;
        }
        testOverridePlayers.add(uuid);
        tagManager.applyTag(player);
        animationManager.playJoinBurst(player);
        return true;
    }

    public void deactivatePlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        preLoginCache.remove("uuid:" + uuid);
        verifiedPlayers.remove(uuid);
        testOverridePlayers.remove(uuid);
        verifiedVersions.remove(uuid);
        tagManager.removeTag(player);
        animationManager.removePlayerEffects(uuid);
    }

    public boolean isFrostPlayer(UUID uuid) {
        return verifiedPlayers.contains(uuid) || testOverridePlayers.contains(uuid);
    }

    public String getVerifiedVersion(UUID uuid) {
        return verifiedVersions.getOrDefault(uuid, "");
    }

    public int getActiveFrostCount() {
        int count = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isFrostPlayer(player.getUniqueId())) {
                count++;
            }
        }
        return count;
    }

    public VerifyClient getVerifyClient() {
        return verifyClient;
    }

    public ClientCompat getCompat() {
        return compat;
    }

    public FrostTagManager getTagManager() {
        return tagManager;
    }

    public FrostAnimationManager getAnimationManager() {
        return animationManager;
    }

    private void scheduleRecheckTask() {
        if (recheckTask != null) {
            recheckTask.cancel();
            recheckTask = null;
        }
        int intervalSec = getConfig().getInt("verify-api.recheck-interval-seconds", 45);
        if (intervalSec <= 0) {
            return;
        }
        long ticks = Math.max(200L, intervalSec * 20L);
        this.recheckTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!verifyClient.isConfigured()) {
                return;
            }
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (testOverridePlayers.contains(player.getUniqueId())) {
                    continue;
                }
                if (shouldWaitForAuthPlugin() && !verifiedPlayers.contains(player.getUniqueId())) {
                    continue;
                }
                verifyAndActivateAsync(player, false);
            }
        }, ticks, ticks);
    }

    private void pruneExpiredPreLoginCache() {
        if (preLoginCache.size() < 64) {
            return;
        }
        long now = System.currentTimeMillis();
        preLoginCache.entrySet().removeIf(entry -> entry.getValue().expiresAtMs() < now);
    }

    private static String buildAddressCacheKey(String username, InetAddress address) {
        String normalizedIp = VerifyClient.normalizeIp(address);
        if (normalizedIp.isEmpty() || username == null || username.isBlank()) {
            return "";
        }
        return "addr:" + normalizedIp + "|" + username.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Upgrade v1 configs to v2 visual/join-message defaults without overwriting custom API/offline settings.
     */
    private void migrateLegacyConfigIfNeeded() {
        var cfg = getConfig();
        if (cfg.getInt("config-version", 1) >= CURRENT_CONFIG_VERSION) {
            return;
        }

        if (!cfg.isSet("verify-api.pre-login-timeout-ms")) {
            cfg.set("verify-api.pre-login-timeout-ms", 1800);
        }
        if (!cfg.isSet("join-message.enabled")) {
            cfg.set("join-message.enabled", true);
        }
        if (!cfg.isSet("join-message.format")) {
            cfg.set(
                "join-message.format",
                "<#E0FBFF>❄ <gradient:#FFFFFF:#7DD3FC:#38BDF8><bold>[Frost]</bold></gradient> "
                    + "<yellow><player> joined the game</yellow> <gradient:#BAE6FD:#38BDF8>from Frost Launcher</gradient>"
            );
        }
        if (!cfg.isSet("join-message.announce-if-verified-late")) {
            cfg.set("join-message.announce-if-verified-late", false);
        }

        if ("<gradient:#7dd3fc:#e0f2fe><bold>[❄ Frost]</bold></gradient> ".equals(cfg.getString("tag.format-modern"))) {
            cfg.set("tag.format-modern", "<#E0FBFF>❄ <gradient:#FFFFFF:#7DD3FC:#38BDF8:#E0F2FE><bold>[Frost]</bold></gradient> ");
        }
        if ("&b&l[Frost]&r ".equals(cfg.getString("tag.format-legacy-safe"))) {
            cfg.set("tag.format-legacy-safe", "&f&l[&b&lFrost&f&l]&r ");
        }

        if (cfg.getInt("animation.tick-interval", 4) == 4) {
            cfg.set("animation.tick-interval", 2);
        }
        if ("END_ROD".equals(cfg.getString("animation.particles.secondary"))) {
            cfg.set("animation.particles.secondary", "GLOW");
        }
        if (!cfg.isSet("animation.particles.crown-particle")) {
            cfg.set("animation.particles.crown-particle", "END_ROD");
        }
        if (!cfg.isSet("animation.particles.dust-aura")) {
            cfg.set("animation.particles.dust-aura", true);
        }
        if (Double.compare(cfg.getDouble("animation.particles.helix-radius", 0.72), 0.72) == 0) {
            cfg.set("animation.particles.helix-radius", 0.78);
        }

        if (!cfg.isSet("animation.display-aura.glow-brightness")) {
            cfg.set("animation.display-aura.glow-brightness", 15);
        }
        if (!cfg.isSet("animation.display-aura.show-to-self")) {
            cfg.set("animation.display-aura.show-to-self", false);
        }
        if (!cfg.isSet("animation.display-aura.shimmer-template")) {
            cfg.set(
                "animation.display-aura.shimmer-template",
                "<#E0FBFF>{sparkle} <gradient:#0284C7:#7DD3FC:#FFFFFF:#BAE6FD:#0284C7:{phase}><bold>[Frost]</bold></gradient> <#E0FBFF>{sparkle}"
            );
        }
        if (!cfg.isSet("animation.display-aura.shimmer-steps")) {
            cfg.set("animation.display-aura.shimmer-steps", 16);
        }
        List<String> oldFrames = cfg.getStringList("animation.display-aura.frames");
        if (oldFrames.size() == 3
            && oldFrames.get(0).contains("FROST")
            && oldFrames.get(1).contains("✦ FROST ✦")) {
            cfg.set("animation.display-aura.frames", List.of());
        }

        cfg.set("config-version", CURRENT_CONFIG_VERSION);
        saveConfig();
        getLogger().info("Upgraded FrostCollab config.yml to config-version " + CURRENT_CONFIG_VERSION + ".");
    }
}
