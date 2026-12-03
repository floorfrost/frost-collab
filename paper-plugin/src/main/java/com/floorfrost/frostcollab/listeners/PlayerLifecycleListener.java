package com.floorfrost.frostcollab.listeners;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Coordinates join verification, chat prefix rendering, world transitions, and quit cleanup.
 */
public final class PlayerLifecycleListener implements Listener {
    private final FrostCollabPlugin plugin;

    public PlayerLifecycleListener(FrostCollabPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getAnimationManager().syncViewerVisibility(player);

        if (plugin.shouldWaitForAuthPlugin()) {
            return;
        }
        plugin.verifyAndActivateAsync(player);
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
        if (!plugin.isFrostPlayer(player.getUniqueId())) {
            return;
        }
        Component tag = plugin.getTagManager().getModernTag();
        ChatRenderer previous = event.renderer();
        event.renderer((source, sourceDisplayName, message, viewer) ->
            previous.render(source, tag.append(sourceDisplayName), message, viewer)
        );
    }
}
