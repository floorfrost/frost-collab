package com.floorfrost.frostcollab;

import com.floorfrost.frostcollab.commands.FrostCollabCommand;
import com.floorfrost.frostcollab.compat.ClientCompat;
import com.floorfrost.frostcollab.display.FrostAnimationManager;
import com.floorfrost.frostcollab.display.FrostTagManager;
import com.floorfrost.frostcollab.hooks.AuthMeReflectionHook;
import com.floorfrost.frostcollab.hooks.FrostPlaceholderExpansion;
import com.floorfrost.frostcollab.listeners.PlayerLifecycleListener;
import com.floorfrost.frostcollab.style.PlayerTagStore;
import com.floorfrost.frostcollab.style.PlayerTagStore.PlayerRecord;
import com.floorfrost.frostcollab.style.PresetRegistry;
import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import com.floorfrost.frostcollab.verify.VerifyClient;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Main entrypoint for FrostCollab on Paper 26.1 - 26.3 (presets, self-effect pause, and launcher verification).
 */
public final class FrostCollabPlugin extends JavaPlugin {
    private static final int CURRENT_CONFIG_VERSION = 4;
    private static final long PRE_LOGIN_CACHE_TTL_MS = 30_000L;

    private record CachedVerification(VerifyClient.VerifyResult result, long expiresAtMs) {}
    public record TestStyleOverride(String preset, String extraTag) {}

    private final Set<UUID> verifiedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> authUnlockedPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, TestStyleOverride> testOverrides = new ConcurrentHashMap<>();
    private final Map<UUID, String> verifiedVersions = new ConcurrentHashMap<>();
    private final Map<String, CachedVerification> preLoginCache = new ConcurrentHashMap<>();
    private final Set<String> trustedTagManagers = ConcurrentHashMap.newKeySet();

    private VerifyClient verifyClient;
    private ClientCompat compat;
    private PresetRegistry presetRegistry;
    private PlayerTagStore playerTagStore;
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
        this.presetRegistry = new PresetRegistry(getConfig());
        this.playerTagStore = new PlayerTagStore(getDataFolder(), getLogger());
        this.playerTagStore.load(getConfig());
        loadTrustedTagManagers();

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

        FrostCollabCommand commandHandler = new FrostCollabCommand(this);
        PluginCommand mainCmd = getCommand("frostcollab");
        if (mainCmd != null) {
            mainCmd.setExecutor(commandHandler);
            mainCmd.setTabCompleter(commandHandler);
        }
        PluginCommand effectCmd = getCommand("frosteffect");
        if (effectCmd != null) {
            effectCmd.setExecutor(commandHandler);
            effectCmd.setTabCompleter(commandHandler);
        }

        scheduleRecheckTask();
        if (!verifyClient.isConfigured()) {
            getLogger().warning("verify-api.url is not configured; only assigned player tags and /fc test will activate.");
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
            tagManager.cleanupTeams();
        }
        verifiedPlayers.clear();
        authUnlockedPlayers.clear();
        testOverrides.clear();
        verifiedVersions.clear();
        preLoginCache.clear();
        trustedTagManagers.clear();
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
        presetRegistry.reload(getConfig());
        playerTagStore.load(getConfig());
        loadTrustedTagManagers();
        tagManager.reload(getConfig());
        animationManager.reload(getConfig());
        scheduleRecheckTask();

        for (Player player : Bukkit.getOnlinePlayers()) {
            refreshPlayerPresentation(player, false);
            animationManager.syncViewerVisibility(player);
        }
    }

    public boolean shouldWaitForAuthPlugin() {
        return authHookRegistered && getConfig().getBoolean("offline-security.require-auth-plugin-login", false);
    }

    public boolean hasAdminAccess(CommandSender sender) {
        if (sender.hasPermission("frostcollab.admin")) {
            return true;
        }
        if (sender instanceof Player player) {
            return hasTrustedManagerPrivilege(player);
        }
        return false;
    }

    public boolean hasTagManagementAccess(CommandSender sender) {
        if (sender.hasPermission("frostcollab.admin") || sender.hasPermission("frostcollab.tag")) {
            return true;
        }
        if (sender instanceof Player player) {
            if (hasTrustedManagerPrivilege(player)) {
                return true;
            }
            if (shouldWaitForAuthPlugin() && !authUnlockedPlayers.contains(player.getUniqueId())) {
                return false;
            }
            PlayerRecord rec = playerTagStore.get(player.getName());
            return rec != null && "owner".equalsIgnoreCase(rec.extraTag()) && isPlayerStyled(player);
        }
        return false;
    }

    private boolean hasTrustedManagerPrivilege(Player player) {
        if (shouldWaitForAuthPlugin() && !authUnlockedPlayers.contains(player.getUniqueId())) {
            return false;
        }
        return trustedTagManagers.contains(player.getName().toLowerCase(Locale.ROOT));
    }

    public void onPlayerAuthAuthenticated(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        authUnlockedPlayers.add(player.getUniqueId());
        refreshPlayerPresentation(player, true);
        verifyAndActivateAsync(player, false);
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
        refreshPlayerPresentation(player, playBurstIfNew && newlyVerified);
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
                        ResolvedStyle style = resolveEffectiveStyle(player);
                        Component msg = tagManager.formatJoinMessage(player.getName(), style, true, result.launcherVersion());
                        Bukkit.broadcast(msg);
                    }
                } else {
                    verifiedPlayers.remove(uuid);
                    verifiedVersions.remove(uuid);
                    refreshPlayerPresentation(player, false);
                }
            })
        );
    }

    public void refreshPlayerPresentation(Player player, boolean playBurst) {
        if (player == null || !player.isOnline()) {
            return;
        }
        ResolvedStyle style = resolveEffectiveStyle(player);
        if (style == null) {
            tagManager.removeTag(player);
            animationManager.removePlayerEffects(player.getUniqueId());
            return;
        }
        tagManager.applyTag(player, style);
        if (isEffectsPausedFor(player)) {
            animationManager.removePlayerEffects(player.getUniqueId());
        } else if (playBurst) {
            animationManager.playJoinBurst(player, style);
        }
    }

    public ResolvedStyle resolveEffectiveStyle(Player player) {
        if (player == null) {
            return null;
        }
        return resolveEffectiveStyle(player.getUniqueId(), player.getName());
    }

    public ResolvedStyle resolveEffectiveStyle(UUID uuid, String username) {
        if (uuid != null) {
            TestStyleOverride test = testOverrides.get(uuid);
            if (test != null) {
                return presetRegistry.resolve(test.preset(), test.extraTag());
            }
        }
        if (shouldWaitForAuthPlugin() && uuid != null && !authUnlockedPlayers.contains(uuid)) {
            return null;
        }
        boolean launcherVerified = uuid != null && verifiedPlayers.contains(uuid);
        PlayerRecord assignment = playerTagStore.get(username);
        if (assignment != null && assignment.hasAssignedStyle() && (assignment.alwaysActive() || launcherVerified)) {
            return presetRegistry.resolve(assignment.preset(), assignment.extraTag());
        }
        if (launcherVerified) {
            return presetRegistry.resolve("frost", null);
        }
        return null;
    }

    public boolean isPlayerStyled(Player player) {
        return resolveEffectiveStyle(player) != null;
    }

    public boolean isEffectsPausedFor(Player player) {
        if (player == null) {
            return false;
        }
        if (testOverrides.containsKey(player.getUniqueId())) {
            return false;
        }
        return playerTagStore.isEffectsPaused(player.getName());
    }

    public boolean setSelfEffectsPaused(Player player, boolean paused) {
        if (player == null) {
            return false;
        }
        boolean stored = playerTagStore.setEffectsPaused(player.getName(), paused);
        if (stored) {
            animationManager.removePlayerEffects(player.getUniqueId());
        } else {
            ResolvedStyle style = resolveEffectiveStyle(player);
            if (style != null) {
                animationManager.playJoinBurst(player, style);
            }
        }
        return stored;
    }

    public PlayerRecord assignPlayerTag(String targetName, String presetId, String extraTagId) {
        PlayerRecord rec = playerTagStore.assignTag(targetName, presetId, extraTagId, true);
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null && online.isOnline()) {
            refreshPlayerPresentation(online, true);
        }
        return rec;
    }

    public PlayerRecord setPlayerExtraTag(String targetName, String extraTagId) {
        PlayerRecord rec = playerTagStore.updateExtraTag(targetName, extraTagId);
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null && online.isOnline()) {
            refreshPlayerPresentation(online, false);
        }
        return rec;
    }

    public boolean clearPlayerTag(String targetName) {
        boolean cleared = playerTagStore.clearTag(targetName);
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null && online.isOnline()) {
            refreshPlayerPresentation(online, false);
        }
        return cleared;
    }

    public boolean toggleTestOverride(Player player, String presetId, String extraTagId) {
        UUID uuid = player.getUniqueId();
        boolean hasExplicitPreset = presetId != null && !presetId.isBlank();
        if (!hasExplicitPreset && testOverrides.remove(uuid) != null) {
            refreshPlayerPresentation(player, false);
            return false;
        }
        String resolvedPreset = hasExplicitPreset ? presetId : "frost";
        testOverrides.put(uuid, new TestStyleOverride(resolvedPreset, extraTagId == null ? "" : extraTagId));
        refreshPlayerPresentation(player, true);
        return true;
    }

    public void deactivatePlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        preLoginCache.remove("uuid:" + uuid);
        verifiedPlayers.remove(uuid);
        authUnlockedPlayers.remove(uuid);
        testOverrides.remove(uuid);
        verifiedVersions.remove(uuid);
        tagManager.removeTag(player);
        animationManager.removePlayerEffects(uuid);
    }

    public boolean isFrostPlayer(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return player != null ? isPlayerStyled(player) : verifiedPlayers.contains(uuid) || testOverrides.containsKey(uuid);
    }

    public boolean isVerifiedViaLauncher(UUID uuid) {
        return verifiedPlayers.contains(uuid);
    }

    public String getVerifiedVersion(UUID uuid) {
        return verifiedVersions.getOrDefault(uuid, "");
    }

    public int getActiveStyledCount() {
        int count = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isPlayerStyled(player)) {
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

    public PresetRegistry getPresetRegistry() {
        return presetRegistry;
    }

    public PlayerTagStore getPlayerTagStore() {
        return playerTagStore;
    }

    public FrostTagManager getTagManager() {
        return tagManager;
    }

    public FrostAnimationManager getAnimationManager() {
        return animationManager;
    }

    private void loadTrustedTagManagers() {
        trustedTagManagers.clear();
        for (String name : getConfig().getStringList("tag-command.trusted-players")) {
            if (name != null && !name.isBlank()) {
                trustedTagManagers.add(name.trim().toLowerCase(Locale.ROOT));
            }
        }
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
                if (testOverrides.containsKey(player.getUniqueId())) {
                    continue;
                }
                if (shouldWaitForAuthPlugin() && !authUnlockedPlayers.contains(player.getUniqueId())) {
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
     * Upgrade older v1/v2 configs cleanly to v3 preset + collaborator + self-toggle schema without erasing user settings.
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
        cfg.set("join-message.format", "<tag><yellow><player> joined the game</yellow> <gradient:#BAE6FD:#38BDF8>from Frost Launcher</gradient>");
        if (!cfg.isSet("join-message.custom-tag-format")) {
            cfg.set("join-message.custom-tag-format", "<tag><yellow><player> joined the game</yellow>");
        }
        if (!cfg.isSet("join-message.customize-always-active")) {
            cfg.set("join-message.customize-always-active", true);
        }
        if (!cfg.isSet("join-message.announce-if-verified-late")) {
            cfg.set("join-message.announce-if-verified-late", false);
        }

        if (!cfg.isSet("tag-command.trusted-players")) {
            cfg.set("tag-command.trusted-players", List.of("D4RKANI"));
        }

        if (!cfg.isSet("players.D4RKANI")) {
            cfg.set("players.D4RKANI.preset", "dark");
            cfg.set("players.D4RKANI.extra-tag", "owner");
            cfg.set("players.D4RKANI.always-active", true);
        }

        if (!cfg.isSet("presets.dark")) {
            cfg.set("presets.dark.display-name", "Dark");
            cfg.set("presets.dark.tag-modern", "<#F3E8FF>✦ <gradient:#FFFFFF:#E879F9:#A855F7:#C084FC><bold>[Dark]</bold></gradient> ");
            cfg.set("presets.dark.tag-legacy-safe", "&5&l[&d&lDark&5&l]&r ");
            cfg.set("presets.dark.team-color", "light_purple");
            cfg.set("presets.dark.primary-particle", "WITCH");
            cfg.set("presets.dark.secondary-particle", "PORTAL");
            cfg.set("presets.dark.crown-particle", "WITCH");
            cfg.set("presets.dark.dust-primary", "#A855F7");
            cfg.set("presets.dark.dust-secondary", "#E879F9");
            cfg.set("presets.dark.backdrop-argb", "#9122083A");
        }
        if (!cfg.isSet("presets.pro")) {
            cfg.set("presets.pro.display-name", "Pro");
            cfg.set("presets.pro.tag-modern", "<#DBEAFE>⚡ <gradient:#93C5FD:#2563EB:#1E3A8A:#60A5FA><bold>[Pro]</bold></gradient> ");
            cfg.set("presets.pro.tag-legacy-safe", "&1&l[&9&lPro&1&l]&r ");
            cfg.set("presets.pro.team-color", "blue");
            cfg.set("presets.pro.primary-particle", "NAUTILUS");
            cfg.set("presets.pro.secondary-particle", "ENCHANT");
            cfg.set("presets.pro.crown-particle", "NAUTILUS");
            cfg.set("presets.pro.dust-primary", "#1D4ED8");
            cfg.set("presets.pro.dust-secondary", "#1E3A8A");
            cfg.set("presets.pro.backdrop-argb", "#9107163B");
        }
        if (!cfg.isSet("presets.owner")) {
            cfg.set("presets.owner.display-name", "Owner");
            cfg.set("presets.owner.tag-modern", "<#FEF9C3>★ <gradient:#FFFFFF:#FDE047:#EAB308:#FEF08A><bold>[Owner]</bold></gradient> ");
            cfg.set("presets.owner.tag-legacy-safe", "&6&l[&e&lOwner&6&l]&r ");
            cfg.set("presets.owner.team-color", "yellow");
            cfg.set("presets.owner.primary-particle", "WAX_ON");
            cfg.set("presets.owner.secondary-particle", "END_ROD");
            cfg.set("presets.owner.crown-particle", "END_ROD");
            cfg.set("presets.owner.dust-primary", "#EAB308");
            cfg.set("presets.owner.dust-secondary", "#FEF08A");
            cfg.set("presets.owner.backdrop-argb", "#912E2004");
        }

        // Preserve backwards compatibility for custom defaults upgraded earlier from v1 -> v2
        if (new HashSet<>(cfg.getKeys(false)).contains("animation")) {
            if (cfg.getInt("animation.tick-interval", 4) == 4) {
                cfg.set("animation.tick-interval", 2);
            }
            if (!cfg.isSet("animation.particles.dust-aura")) {
                cfg.set("animation.particles.dust-aura", true);
            }
            if (!cfg.isSet("animation.display-aura.glow-brightness")) {
                cfg.set("animation.display-aura.glow-brightness", 15);
            }
        }

        // Upgrade v3 -> v4: separate inline nametag/chat/tab badge from overhead TextDisplay
        cfg.set("presets.frost.overhead-enabled", true);
        String currentFrostShimmer = cfg.getString("presets.frost.shimmer-template", "");
        if (currentFrostShimmer.isBlank() || currentFrostShimmer.contains("[Frost]")) {
            cfg.set(
                "presets.frost.shimmer-template",
                "<#E0FBFF>{sparkle} <gradient:#0284C7:#7DD3FC:#FFFFFF:#BAE6FD:#0284C7:{phase}><bold>Frost Launcher</bold></gradient> <#E0FBFF>{sparkle}"
            );
        }
        if (!cfg.isSet("presets.dark.overhead-enabled")) {
            cfg.set("presets.dark.overhead-enabled", false);
        }
        if (!cfg.isSet("presets.pro.overhead-enabled")) {
            cfg.set("presets.pro.overhead-enabled", false);
        }
        if (!cfg.isSet("presets.owner.overhead-enabled")) {
            cfg.set("presets.owner.overhead-enabled", true);
        }

        cfg.set("config-version", CURRENT_CONFIG_VERSION);
        saveConfig();
        getLogger().info("Upgraded FrostCollab config.yml to config-version " + CURRENT_CONFIG_VERSION + ".");
    }
}
