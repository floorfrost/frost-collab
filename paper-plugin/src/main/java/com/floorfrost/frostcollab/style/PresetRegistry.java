package com.floorfrost.frostcollab.style;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Registry of FrostCollab style presets (frost, dark, pro, owner, plus custom config presets).
 */
public final class PresetRegistry {
    public record ResolvedStyle(TagPreset primary, TagPreset extra, String teamKey) {
        public boolean isDual() {
            return extra != null;
        }

        public List<TagPreset> overheadPresets() {
            List<TagPreset> list = new ArrayList<>(2);
            if (extra != null && extra.overheadEnabled()) {
                list.add(extra);
            }
            if (primary.overheadEnabled()) {
                list.add(primary);
            }
            return list;
        }

        public boolean hasOverhead() {
            return (extra != null && extra.overheadEnabled()) || primary.overheadEnabled();
        }

        public boolean hasStackedOverhead() {
            return extra != null && extra.overheadEnabled() && primary.overheadEnabled();
        }

        public TagPreset overheadBackdropPreset() {
            if (extra != null && extra.overheadEnabled()) {
                return extra;
            }
            return primary.overheadEnabled() ? primary : null;
        }

        public Component combinedModernTag() {
            if (extra == null || (extra.overheadEnabled() && !primary.overheadEnabled())) {
                return primary.modernTag();
            }
            return primary.modernTag().append(extra.modernTag());
        }

        public Component combinedLegacyTag() {
            if (extra == null || (extra.overheadEnabled() && !primary.overheadEnabled())) {
                return primary.legacyTag();
            }
            return primary.legacyTag().append(extra.legacyTag());
        }

        public String teamName() {
            return "fc_" + teamKey;
        }
    }

    private volatile Map<String, TagPreset> presets = Map.of();

    public PresetRegistry(FileConfiguration config) {
        reload(config);
    }

    public void reload(FileConfiguration config) {
        Map<String, TagPreset> builtIns = createBuiltIns();

        // Allow top-level tag.* overrides for the default frost preset if customized by admins
        TagPreset frost = builtIns.get("frost");
        if (frost != null) {
            String customModern = config.getString("tag.format-modern");
            String customLegacy = config.getString("tag.format-legacy-safe");
            frost = frost.withTagStrings(customModern, customLegacy);
            builtIns.put("frost", frost);
        }

        Map<String, TagPreset> resolved = new LinkedHashMap<>();
        ConfigurationSection section = config.getConfigurationSection("presets");

        for (Map.Entry<String, TagPreset> entry : builtIns.entrySet()) {
            ConfigurationSection override = section != null ? section.getConfigurationSection(entry.getKey()) : null;
            resolved.put(entry.getKey(), TagPreset.fromConfigSection(entry.getKey(), override, entry.getValue()));
        }

        TagPreset fallback = resolved.get("frost");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                String cleanId = TagPreset.sanitizeId(key);
                if (cleanId.isEmpty() || resolved.containsKey(cleanId)) {
                    continue;
                }
                resolved.put(cleanId, TagPreset.fromConfigSection(cleanId, section.getConfigurationSection(key), fallback));
            }
        }

        this.presets = Collections.unmodifiableMap(resolved);
    }

    public TagPreset getDefaultFrost() {
        TagPreset frost = presets.get("frost");
        return frost != null ? frost : presets.values().iterator().next();
    }

    public TagPreset getOrNull(String id) {
        String clean = TagPreset.sanitizeId(id);
        return clean.isEmpty() ? null : presets.get(clean);
    }

    public Collection<TagPreset> allPresets() {
        return presets.values();
    }

    public ResolvedStyle resolve(String primaryId, String extraId) {
        TagPreset primary = getOrNull(primaryId);
        if (primary == null) {
            primary = getDefaultFrost();
        }
        TagPreset extra = getOrNull(extraId);
        if (extra != null && extra.id().equals(primary.id())) {
            extra = null;
        }
        String rawKey = extra == null ? primary.id() : primary.id() + "_" + extra.id();
        String safeKey = rawKey.length() > 28 ? rawKey.substring(0, 28) : rawKey;
        return new ResolvedStyle(primary, extra, safeKey);
    }

    private static Map<String, TagPreset> createBuiltIns() {
        Map<String, TagPreset> map = new LinkedHashMap<>();

        map.put("frost", new TagPreset(
            "frost",
            "Frost",
            "<#E0FBFF>❄ <gradient:#FFFFFF:#7DD3FC:#38BDF8:#E0F2FE><bold>[Frost]</bold></gradient> ",
            "&f&l[&b&lFrost&f&l]&r ",
            NamedTextColor.AQUA,
            Particle.SNOWFLAKE,
            Particle.GLOW,
            Particle.END_ROD,
            Color.fromRGB(56, 189, 248),
            Color.fromRGB(224, 248, 255),
            Color.fromARGB(135, 8, 34, 68),
            true,
            "<#E0FBFF>{sparkle} <gradient:#0284C7:#7DD3FC:#FFFFFF:#BAE6FD:#0284C7:{phase}><bold>Frost Launcher</bold></gradient> <#E0FBFF>{sparkle}",
            List.of("❄", "✦", "❄", "✧")
        ));

        map.put("dark", new TagPreset(
            "dark",
            "Dark",
            "<#F3E8FF>✦ <gradient:#FFFFFF:#E879F9:#A855F7:#C084FC><bold>[Dark]</bold></gradient> ",
            "&5&l[&d&lDark&5&l]&r ",
            NamedTextColor.LIGHT_PURPLE,
            TagPreset.resolveParticle("WITCH", Particle.PORTAL),
            Particle.PORTAL,
            TagPreset.resolveParticle("WITCH", Particle.PORTAL),
            Color.fromRGB(168, 85, 247),
            Color.fromRGB(232, 121, 249),
            Color.fromARGB(145, 34, 8, 58),
            false,
            "<#F3E8FF>{sparkle} <gradient:#7E22CE:#C084FC:#FFFFFF:#E879F9:#7E22CE:{phase}><bold>[Dark]</bold></gradient> <#F3E8FF>{sparkle}",
            List.of("✦", "✧", "✦", "◆")
        ));

        map.put("pro", new TagPreset(
            "pro",
            "Pro",
            "<#DBEAFE>⚡ <gradient:#93C5FD:#2563EB:#1E3A8A:#60A5FA><bold>[Pro]</bold></gradient> ",
            "&1&l[&9&lPro&1&l]&r ",
            NamedTextColor.BLUE,
            TagPreset.resolveParticle("NAUTILUS", Particle.END_ROD),
            TagPreset.resolveParticle("ENCHANT", Particle.END_ROD),
            TagPreset.resolveParticle("NAUTILUS", Particle.END_ROD),
            Color.fromRGB(29, 78, 216),
            Color.fromRGB(30, 58, 138),
            Color.fromARGB(145, 7, 22, 59),
            false,
            "<#DBEAFE>{sparkle} <gradient:#1E3A8A:#2563EB:#BFDBFE:#1D4ED8:#1E3A8A:{phase}><bold>[Pro]</bold></gradient> <#DBEAFE>{sparkle}",
            List.of("⚡", "✦", "⚡", "✧")
        ));

        map.put("owner", new TagPreset(
            "owner",
            "Owner",
            "<#FEF9C3>★ <gradient:#FFFFFF:#FDE047:#EAB308:#FEF08A><bold>[Owner]</bold></gradient> ",
            "&6&l[&e&lOwner&6&l]&r ",
            NamedTextColor.YELLOW,
            TagPreset.resolveParticle("WAX_ON", Particle.END_ROD),
            Particle.END_ROD,
            Particle.END_ROD,
            Color.fromRGB(234, 179, 8),
            Color.fromRGB(254, 240, 138),
            Color.fromARGB(145, 46, 32, 4),
            true,
            "<#FEF9C3>★ <gradient:#CA8A04:#FDE047:#FFFFFF:#FEF08A:#CA8A04:{phase}><bold>[Owner]</bold></gradient> <#FEF9C3>★",
            List.of("★", "✦", "★", "✧")
        ));

        return map;
    }
}
