package com.floorfrost.frostcollab;

import com.floorfrost.frostcollab.commands.FrostCollabCommand;
import com.floorfrost.frostcollab.compat.ClientCompat;
import com.floorfrost.frostcollab.display.FrostAnimationManager;
import com.floorfrost.frostcollab.display.FrostTagManager;
import com.floorfrost.frostcollab.hooks.AuthMeReflectionHook;
import com.floorfrost.frostcollab.hooks.FrostPlaceholderExpansion;
import com.floorfrost.frostcollab.listeners.PlayerLifecycleListener;
import com.floorfrost.frostcollab.verify.VerifyClient;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Main entrypoint for FrostCollab on Paper 26.3 (ViaBackwards + GeyserMC + offline-mode safe).
 */
public final class FrostCollabPlugin extends JavaPlugin {
    private final Set<UUID> verifiedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> testOverridePlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> verifiedVersions = new ConcurrentHashMap<>();

    private VerifyClient verifyClient;
    private ClientCompat compat;
    private FrostTagManager tagManager;
    private FrostAnimationManager animationManager;
    private BukkitTask recheckTask;
    private boolean authHookRegistered;

    @Override
    public void onEnable() {
        saveDefaultConfig();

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
            getLogger().warning("verify-api.url or verify-api.server-api-key is still placeholder; use /frostcollab test <player> to preview locally.");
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
    }

    public void reloadPluginConfig() {
        reloadConfig();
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

    public void verifyAndActivateAsync(Player player) {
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
                    boolean newlyVerified = verifiedPlayers.add(uuid);
                    if (!result.launcherVersion().isEmpty()) {
                        verifiedVersions.put(uuid, result.launcherVersion());
                    }
                    tagManager.applyTag(player);
                    if (newlyVerified) {
                        animationManager.playJoinBurst(player);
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
                verifyAndActivateAsync(player);
            }
        }, ticks, ticks);
    }
}
