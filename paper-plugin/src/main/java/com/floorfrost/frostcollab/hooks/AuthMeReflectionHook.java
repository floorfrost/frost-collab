package com.floorfrost.frostcollab.hooks;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Optional AuthMe hook using reflection so Frost badges unlock only after offline /login succeeds.
 */
public final class AuthMeReflectionHook implements Listener {
    private AuthMeReflectionHook() {}

    @SuppressWarnings("unchecked")
    public static boolean tryRegister(FrostCollabPlugin plugin) {
        if (Bukkit.getPluginManager().getPlugin("AuthMe") == null) {
            return false;
        }
        try {
            Class<?> rawClass = Class.forName("fr.xephi.authme.events.LoginEvent");
            if (!Event.class.isAssignableFrom(rawClass)) {
                return false;
            }
            Class<? extends Event> loginEventClass = (Class<? extends Event>) rawClass;
            AuthMeReflectionHook listener = new AuthMeReflectionHook();
            Bukkit.getPluginManager().registerEvent(
                loginEventClass,
                listener,
                EventPriority.MONITOR,
                (ignored, event) -> {
                    if (!loginEventClass.isInstance(event)) {
                        return;
                    }
                    try {
                        Object playerObj = loginEventClass.getMethod("getPlayer").invoke(event);
                        if (playerObj instanceof Player player) {
                            plugin.onPlayerAuthAuthenticated(player);
                        }
                    } catch (Throwable ignoredErr) {
                        // Never disrupt AuthMe login flow.
                    }
                },
                plugin,
                true
            );
            return true;
        } catch (Throwable ex) {
            plugin.getLogger().warning("AuthMe detected but LoginEvent hook unavailable: " + ex.getMessage());
            return false;
        }
    }
}
