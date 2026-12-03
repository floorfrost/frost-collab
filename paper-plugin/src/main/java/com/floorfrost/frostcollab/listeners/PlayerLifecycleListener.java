package com.floorfrost.frostcollab.listeners;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import com.floorfrost.frostcollab.verify.VerifyClient;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Coordinates pre-login verification, custom rank/Frost join messages, chat prefixes, and effect cleanup.
 */
public final class PlayerLifecycleListener implements Listener {
    private final FrostCollabPlugin plugin;

    public PlayerLifecycleListener(FrostCollabPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAsyncPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        plugin.preLoginVerifySync(event.getName(), event.getUniqueId(), event.getAddress());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getAnimationManager().syncViewerVisibility(player);

        if (plugin.shouldWaitForAuthPlugin()) {
            return;
        }

        VerifyClient.VerifyResult cached = plugin.consumePreLoginVerification(player);
        if (cached.verified()) {
            plugin.activateVerifiedPlayer(player, cached.launcherVersion(), true);
            ResolvedStyle style = plugin.resolveEffectiveStyle(player);
            if (plugin.getTagManager().shouldCustomizeLauncherJoin() && event.joinMessage() != null && style != null) {
                event.joinMessage(plugin.getTagManager().formatJoinMessage(player.getName(), style, true, cached.launcherVersion()));
            }
            return;
        }

        // Apply always-active collaborator/granted rank styles immediately on join
        ResolvedStyle alwaysStyle = plugin.resolveEffectiveStyle(player);
        if (alwaysStyle != null) {
            plugin.refreshPlayerPresentation(player, true);
            if (plugin.getTagManager().shouldCustomizeAlwaysActiveJoin() && event.joinMessage() != null) {
                event.joinMessage(plugin.getTagManager().formatJoinMessage(player.getName(), alwaysStyle, false, ""));
            }
        }

        plugin.verifyAndActivateAsync(player, true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        plugin.getAnimationManager().removePlayerEffects(player.getUniqueId());
        plugin.getAnimationManager().syncViewerVisibility(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.deactivatePlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        if (!plugin.getTagManager().shouldApplyChatPrefix()) {
            return;
        }
        Player player = event.getPlayer();
        ResolvedStyle style = plugin.resolveEffectiveStyle(player);
        if (style == null) {
            return;
        }
        Component tag = style.combinedModernTag();
        ChatRenderer previous = event.renderer();
        event.renderer((source, sourceDisplayName, message, viewer) ->
            previous.render(source, tag.append(sourceDisplayName), message, viewer)
        );
    }
}
