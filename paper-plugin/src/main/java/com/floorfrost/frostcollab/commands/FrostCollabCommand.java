package com.floorfrost.frostcollab.commands;

import com.floorfrost.frostcollab.FrostCollabPlugin;
import com.floorfrost.frostcollab.style.PlayerTagStore.PlayerRecord;
import com.floorfrost.frostcollab.style.PresetRegistry.ResolvedStyle;
import com.floorfrost.frostcollab.style.TagPreset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * Handles /frostcollab (/fc) admin/tag management and /frosteffect (/fe) self-effect toggle commands.
 */
public final class FrostCollabCommand implements CommandExecutor, TabCompleter {
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("effect", "toggle", "pause", "resume", "tag", "status", "reload", "verify", "test");
    private static final List<String> TAG_MANAGED_SUBCOMMANDS = List.of("effect", "toggle", "pause", "resume", "tag", "status", "test");
    private static final List<String> SELF_SUBCOMMANDS = List.of("effect", "toggle", "pause", "resume");
    private static final List<String> EFFECT_ACTIONS = List.of("toggle", "on", "off", "pause", "resume", "status");
    private static final List<String> TAG_ACTIONS = List.of("give", "extra", "clear", "remove", "list", "presets");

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
        if ("frosteffect".equalsIgnoreCase(command.getName())) {
            return handleEffectCommand(sender, args, 0);
        }

        if (args.length == 0) {
            if (plugin.hasAdminAccess(sender) || plugin.hasTagManagementAccess(sender)) {
                return handleStatus(sender);
            }
            return handleEffectCommand(sender, args, 0);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "effect" -> handleEffectCommand(sender, args, 1);
            case "toggle" -> handleEffectDirectAction(sender, "toggle");
            case "pause", "off" -> handleEffectDirectAction(sender, "pause");
            case "resume", "on" -> handleEffectDirectAction(sender, "resume");
            case "tag" -> handleTagCommand(sender, args);
            case "status" -> requireTagOrAdmin(sender) && handleStatus(sender);
            case "reload" -> requireAdmin(sender) && handleReload(sender);
            case "verify" -> requireAdmin(sender) && handleVerify(sender, args);
            case "test" -> requireTagOrAdmin(sender) && handleTest(sender, args);
            default -> {
                sendUsage(sender);
                yield true;
            }
        };
    }

    private boolean handleEffectCommand(CommandSender sender, String[] args, int actionIdx) {
        String action = args.length > actionIdx ? args[actionIdx].toLowerCase(Locale.ROOT) : "toggle";
        return handleEffectDirectAction(sender, action);
    }

    private boolean handleEffectDirectAction(CommandSender sender, String action) {
        if (!sender.hasPermission("frostcollab.effect.self")) {
            sender.sendMessage(Component.text("You do not have permission to toggle Frost effects.", NamedTextColor.RED));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("This command can only be run by a player.", NamedTextColor.RED));
            return true;
        }

        boolean currentlyPaused = plugin.isEffectsPausedFor(player);
        if ("status".equals(action)) {
            sender.sendMessage(Component.text(
                "Your visual effects are currently " + (currentlyPaused ? "PAUSED" : "ACTIVE") + ".",
                currentlyPaused ? NamedTextColor.YELLOW : NamedTextColor.AQUA
            ));
            return true;
        }

        boolean targetPaused = switch (action) {
            case "off", "pause", "stop", "disable" -> true;
            case "on", "resume", "start", "enable" -> false;
            case "toggle" -> !currentlyPaused;
            default -> {
                sender.sendMessage(Component.text("Usage: /fe <on|off|pause|resume|toggle|status>", NamedTextColor.GRAY));
                yield currentlyPaused;
            }
        };

        if (!List.of("off", "pause", "stop", "disable", "on", "resume", "start", "enable", "toggle").contains(action)) {
            return true;
        }

        plugin.setSelfEffectsPaused(player, targetPaused);
        boolean styled = plugin.isPlayerStyled(player);
        if (targetPaused) {
            sender.sendMessage(Component.text(
                "Your Frost/tag particles & overhead effects are now PAUSED. Run /fe on to resume anytime.",
                NamedTextColor.YELLOW
            ));
        } else {
            sender.sendMessage(Component.text(
                styled
                    ? "Your Frost/tag particles & overhead effects are now ACTIVE."
                    : "Your effects preference is set to ACTIVE (visible whenever you use Frost Launcher or hold a tag).",
                NamedTextColor.GREEN
            ));
        }
        return true;
    }

    private boolean handleTagCommand(CommandSender sender, String[] args) {
        if (!plugin.hasTagManagementAccess(sender)) {
            sender.sendMessage(Component.text("You do not have permission to manage FrostCollab tags.", NamedTextColor.RED));
            return true;
        }
        if (args.length < 2) {
            sendTagUsage(sender);
            return true;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "presets" -> {
                sender.sendMessage(Component.text("Available FrostCollab tag presets:", NamedTextColor.AQUA));
                for (TagPreset preset : plugin.getPresetRegistry().allPresets()) {
                    sender.sendMessage(
                        Component.text(" - " + preset.id() + ": ", NamedTextColor.GRAY)
                            .append(preset.modernTag())
                    );
                }
                return true;
            }
            case "list" -> {
                Map<String, PlayerRecord> all = plugin.getPlayerTagStore().snapshot();
                List<PlayerRecord> active = new ArrayList<>();
                for (PlayerRecord rec : all.values()) {
                    if (rec.hasAssignedStyle()) {
                        active.add(rec);
                    }
                }
                if (active.isEmpty()) {
                    sender.sendMessage(Component.text("No custom player tags are currently assigned.", NamedTextColor.GRAY));
                    return true;
                }
                sender.sendMessage(Component.text("Assigned FrostCollab tags (" + active.size() + "):", NamedTextColor.AQUA));
                for (PlayerRecord rec : active) {
                    ResolvedStyle style = plugin.getPresetRegistry().resolve(
                        rec.preset().isEmpty() ? "frost" : rec.preset(),
                        rec.extraTag()
                    );
                    sender.sendMessage(
                        Component.text(" - " + rec.username() + ": ", NamedTextColor.WHITE)
                            .append(style.combinedModernTag())
                            .append(Component.text(
                                "(" + style.primary().id()
                                    + (style.extra() != null ? " + " + style.extra().id() : "") + ")",
                                NamedTextColor.GRAY
                            ))
                    );
                }
                return true;
            }
            case "give", "set" -> {
                if (args.length < 4) {
                    sender.sendMessage(Component.text("Usage: /fc tag give <player> <preset> [extraTag]", NamedTextColor.GRAY));
                    return true;
                }
                String targetName = resolveDisplayName(args[2]);
                TagPreset preset = plugin.getPresetRegistry().getOrNull(args[3]);
                if (preset == null) {
                    sender.sendMessage(Component.text("Unknown preset '" + args[3] + "'. Run /fc tag presets to list options.", NamedTextColor.RED));
                    return true;
                }
                String extraId = "";
                if (args.length >= 5 && !isClearKeyword(args[4])) {
                    TagPreset extra = plugin.getPresetRegistry().getOrNull(args[4]);
                    if (extra == null) {
                        sender.sendMessage(Component.text("Unknown extra tag '" + args[4] + "'.", NamedTextColor.RED));
                        return true;
                    }
                    extraId = extra.id();
                }
                plugin.assignPlayerTag(targetName, preset.id(), extraId);
                ResolvedStyle style = plugin.getPresetRegistry().resolve(preset.id(), extraId);
                sender.sendMessage(
                    Component.text("Assigned ", NamedTextColor.GREEN)
                        .append(style.combinedModernTag())
                        .append(Component.text("to " + targetName + ".", NamedTextColor.GREEN))
                );
                return true;
            }
            case "extra" -> {
                if (args.length < 4) {
                    sender.sendMessage(Component.text("Usage: /fc tag extra <player> <preset|none>", NamedTextColor.GRAY));
                    return true;
                }
                String targetName = resolveDisplayName(args[2]);
                String extraId = "";
                if (!isClearKeyword(args[3])) {
                    TagPreset extra = plugin.getPresetRegistry().getOrNull(args[3]);
                    if (extra == null) {
                        sender.sendMessage(Component.text("Unknown extra tag '" + args[3] + "'.", NamedTextColor.RED));
                        return true;
                    }
                    extraId = extra.id();
                }
                plugin.setPlayerExtraTag(targetName, extraId);
                if (extraId.isEmpty()) {
                    sender.sendMessage(Component.text("Cleared secondary tag from " + targetName + ".", NamedTextColor.YELLOW));
                } else {
                    TagPreset extra = plugin.getPresetRegistry().getOrNull(extraId);
                    sender.sendMessage(
                        Component.text("Added secondary tag ", NamedTextColor.GREEN)
                            .append(extra.modernTag())
                            .append(Component.text("to " + targetName + ".", NamedTextColor.GREEN))
                    );
                }
                return true;
            }
            case "clear", "remove" -> {
                if (args.length < 3) {
                    sender.sendMessage(Component.text("Usage: /fc tag clear <player>", NamedTextColor.GRAY));
                    return true;
                }
                String targetName = resolveDisplayName(args[2]);
                boolean removed = plugin.clearPlayerTag(targetName);
                sender.sendMessage(Component.text(
                    removed ? "Removed custom FrostCollab tags from " + targetName + "." : targetName + " has no custom assigned tags.",
                    removed ? NamedTextColor.YELLOW : NamedTextColor.GRAY
                ));
                return true;
            }
            default -> {
                sendTagUsage(sender);
                return true;
            }
        }
    }

    private boolean handleStatus(CommandSender sender) {
        sender.sendMessage(Component.text(
            "FrostCollab v" + plugin.getPluginMeta().getVersion()
                + " | API configured: " + plugin.getVerifyClient().isConfigured()
                + " | Active styled players: " + plugin.getActiveStyledCount()
                + " | Presets: " + plugin.getPresetRegistry().allPresets().size()
                + " | ViaVersion: " + plugin.getCompat().isViaInstalled()
                + " | Floodgate: " + plugin.getCompat().isFloodgateInstalled(),
            NamedTextColor.AQUA
        ));
        return true;
    }

    private boolean handleReload(CommandSender sender) {
        plugin.reloadPluginConfig();
        sender.sendMessage(Component.text("FrostCollab config, presets, and player tags reloaded.", NamedTextColor.GREEN));
        return true;
    }

    private boolean handleVerify(CommandSender sender, String[] args) {
        Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
        if (target == null) {
            sender.sendMessage(Component.text("Specify an online player.", NamedTextColor.RED));
            return true;
        }
        plugin.verifyAndActivateAsync(target, false);
        sender.sendMessage(Component.text("Triggered Frost verification for " + target.getName() + ".", NamedTextColor.AQUA));
        return true;
    }

    private boolean handleTest(CommandSender sender, String[] args) {
        Player target = null;
        String presetId = "";
        String extraId = "";

        if (args.length == 1) {
            target = sender instanceof Player p ? p : null;
        } else {
            Player explicitTarget = Bukkit.getPlayerExact(args[1]);
            if (explicitTarget != null) {
                target = explicitTarget;
                presetId = args.length >= 3 ? args[2] : "";
                extraId = args.length >= 4 ? args[3] : "";
            } else if (sender instanceof Player p && plugin.getPresetRegistry().getOrNull(args[1]) != null) {
                target = p;
                presetId = args[1];
                extraId = args.length >= 3 ? args[2] : "";
            }
        }

        if (target == null) {
            sender.sendMessage(Component.text("Specify an online player or valid preset (e.g. /fc test dark owner).", NamedTextColor.RED));
            return true;
        }
        if (!presetId.isEmpty() && plugin.getPresetRegistry().getOrNull(presetId) == null) {
            sender.sendMessage(Component.text("Unknown preset '" + presetId + "'.", NamedTextColor.RED));
            return true;
        }
        if (!extraId.isEmpty() && plugin.getPresetRegistry().getOrNull(extraId) == null) {
            sender.sendMessage(Component.text("Unknown extra tag '" + extraId + "'.", NamedTextColor.RED));
            return true;
        }

        boolean enabled = plugin.toggleTestOverride(target, presetId, extraId);
        ResolvedStyle style = plugin.resolveEffectiveStyle(target);
        sender.sendMessage(Component.text(
            "Frost preview " + (enabled ? "enabled" : "disabled") + " for " + target.getName() + ".",
            enabled ? NamedTextColor.AQUA : NamedTextColor.YELLOW
        ));
        if (enabled && style != null && plugin.getTagManager().shouldCustomizeLauncherJoin()) {
            sender.sendMessage(
                Component.text("Join preview: ", NamedTextColor.GRAY)
                    .append(plugin.getTagManager().formatJoinMessage(target.getName(), style, true, "preview"))
            );
        }
        return true;
    }

    private boolean requireAdmin(CommandSender sender) {
        if (!plugin.hasAdminAccess(sender)) {
            sender.sendMessage(Component.text("You do not have admin permission for this subcommand.", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private boolean requireTagOrAdmin(CommandSender sender) {
        if (!plugin.hasAdminAccess(sender) && !plugin.hasTagManagementAccess(sender)) {
            sender.sendMessage(Component.text("You do not have permission for this command.", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(
        @NotNull CommandSender sender,
        @NotNull Command command,
        @NotNull String alias,
        @NotNull String[] args
    ) {
        if ("frosteffect".equalsIgnoreCase(command.getName())) {
            return args.length == 1 ? filterPrefix(EFFECT_ACTIONS, args[0]) : List.of();
        }

        if (args.length == 1) {
            List<String> available = plugin.hasAdminAccess(sender)
                ? ADMIN_SUBCOMMANDS
                : plugin.hasTagManagementAccess(sender) ? TAG_MANAGED_SUBCOMMANDS : SELF_SUBCOMMANDS;
            return filterPrefix(available, args[0]);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if ("effect".equals(sub) && args.length == 2) {
            return filterPrefix(EFFECT_ACTIONS, args[1]);
        }

        if ("tag".equals(sub) && plugin.hasTagManagementAccess(sender)) {
            if (args.length == 2) {
                return filterPrefix(TAG_ACTIONS, args[1]);
            }
            String tagAction = args[1].toLowerCase(Locale.ROOT);
            if (args.length == 3 && List.of("give", "set", "extra", "clear", "remove").contains(tagAction)) {
                return filterPrefix(collectKnownAndOnlinePlayerNames(), args[2]);
            }
            if (args.length == 4 && ("give".equals(tagAction) || "set".equals(tagAction))) {
                return filterPrefix(collectPresetIds(false), args[3]);
            }
            if (args.length == 4 && "extra".equals(tagAction)) {
                return filterPrefix(collectPresetIds(true), args[3]);
            }
            if (args.length == 5 && ("give".equals(tagAction) || "set".equals(tagAction))) {
                return filterPrefix(collectPresetIds(true), args[4]);
            }
            return List.of();
        }

        if (("verify".equals(sub) || "test".equals(sub)) && plugin.hasTagManagementAccess(sender)) {
            if (args.length == 2) {
                List<String> opts = new ArrayList<>(collectOnlinePlayerNames());
                if ("test".equals(sub)) {
                    opts.addAll(collectPresetIds(false));
                }
                return filterPrefix(opts, args[1]);
            }
            if ("test".equals(sub) && (args.length == 3 || args.length == 4)) {
                return filterPrefix(collectPresetIds(false), args[args.length - 1]);
            }
        }

        return List.of();
    }

    private List<String> collectPresetIds(boolean includeNone) {
        List<String> ids = new ArrayList<>();
        for (TagPreset preset : plugin.getPresetRegistry().allPresets()) {
            ids.add(preset.id());
        }
        if (includeNone) {
            ids.add("none");
        }
        return ids;
    }

    private List<String> collectOnlinePlayerNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }

    private List<String> collectKnownAndOnlinePlayerNames() {
        List<String> names = new ArrayList<>(collectOnlinePlayerNames());
        for (PlayerRecord rec : plugin.getPlayerTagStore().snapshot().values()) {
            if (names.stream().noneMatch(n -> n.equalsIgnoreCase(rec.username()))) {
                names.add(rec.username());
            }
        }
        return names;
    }

    private static List<String> filterPrefix(List<String> options, String rawPrefix) {
        String prefix = rawPrefix == null ? "" : rawPrefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    private static String resolveDisplayName(String input) {
        Player online = Bukkit.getPlayerExact(input);
        return online != null ? online.getName() : input.trim();
    }

    private static boolean isClearKeyword(String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return v.isEmpty() || "none".equals(v) || "clear".equals(v) || "off".equals(v) || "-".equals(v);
    }

    private void sendUsage(CommandSender sender) {
        if (plugin.hasTagManagementAccess(sender)) {
            sender.sendMessage(Component.text("Usage: /fc <tag|effect|toggle|pause|resume|status|test> [args...]", NamedTextColor.GRAY));
        } else {
            sender.sendMessage(Component.text("Usage: /fe <on|off|pause|resume|toggle|status> (or /fc effect)", NamedTextColor.GRAY));
        }
    }

    private static void sendTagUsage(CommandSender sender) {
        sender.sendMessage(Component.text(
            "Tag usage: /fc tag <give <player> <preset> [extra] | extra <player> <preset|none> | clear <player> | list | presets>",
            NamedTextColor.GRAY
        ));
    }
}
