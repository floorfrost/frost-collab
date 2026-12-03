package com.floorfrost.frostcollab.commands;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Admin command /frostcollab for inspecting status, reloading config, re-verifying, or previewing effects.
 */
public final class FrostCollabCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBCOMMANDS = List.of("status", "reload", "verify", "test");

    private final FrostCollabPlugin plugin;

    public FrostCollabCommand(FrostCollabPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(
        @NotNull CommandSender sender,
        @NotNull Command command,
        @NotNull String label,
        @NotNull String[] args
    ) {
        if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
            sender.sendMessage(Component.text(
                "FrostCollab v" + plugin.getPluginMeta().getVersion()
                    + " | API configured: " + plugin.getVerifyClient().isConfigured()
                    + " | Active Frost players: " + plugin.getActiveFrostCount()
                    + " | ViaVersion: " + plugin.getCompat().isViaInstalled()
                    + " | Floodgate: " + plugin.getCompat().isFloodgateInstalled(),
                NamedTextColor.AQUA
            ));
            return true;
        }

        if ("reload".equalsIgnoreCase(args[0])) {
            plugin.reloadPluginConfig();
            sender.sendMessage(Component.text("FrostCollab config reloaded.", NamedTextColor.GREEN));
            return true;
        }

        if ("verify".equalsIgnoreCase(args[0])) {
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
            if (target == null) {
                sender.sendMessage(Component.text("Specify an online player.", NamedTextColor.RED));
                return true;
            }
            plugin.verifyAndActivateAsync(target);
            sender.sendMessage(Component.text("Triggered Frost verification for " + target.getName() + ".", NamedTextColor.AQUA));
            return true;
        }

        if ("test".equalsIgnoreCase(args[0])) {
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
            if (target == null) {
                sender.sendMessage(Component.text("Specify an online player.", NamedTextColor.RED));
                return true;
            }
            boolean enabled = plugin.toggleTestOverride(target);
            sender.sendMessage(Component.text(
                "Frost preview " + (enabled ? "enabled" : "disabled") + " for " + target.getName() + ".",
                enabled ? NamedTextColor.AQUA : NamedTextColor.YELLOW
            ));
            if (enabled && plugin.getTagManager().shouldCustomizeJoinMessage()) {
                sender.sendMessage(
                    Component.text("Join preview: ", NamedTextColor.GRAY)
                        .append(plugin.getTagManager().formatJoinMessage(target.getName(), "preview"))
                );
            }
            return true;
        }

        sender.sendMessage(Component.text("Usage: /frostcollab <status|reload|verify|test> [player]", NamedTextColor.GRAY));
        return true;
    }

    @Override
    public List<String> onTabComplete(
        @NotNull CommandSender sender,
        @NotNull Command command,
        @NotNull String alias,
        @NotNull String[] args
    ) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase();
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && ("verify".equalsIgnoreCase(args[0]) || "test".equalsIgnoreCase(args[0]))) {
            String prefix = args[1].toLowerCase();
            return Bukkit.getOnlinePlayers().stream()
                .map(Player::getName)
                .filter(name -> name.toLowerCase().startsWith(prefix))
                .toList();
        }
        return List.of();
    }
}
