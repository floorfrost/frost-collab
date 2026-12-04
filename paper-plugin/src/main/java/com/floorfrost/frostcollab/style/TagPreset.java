package com.floorfrost.frostcollab.style;

import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Defines a reusable visual style preset (chat/tab/nametag badge, shimmer gradient, and particle palette).
 */
public final class TagPreset {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final List<String> DEFAULT_SPARKLES = List.of("❄", "✦", "❄", "✧");

    private final String id;
    private final String displayName;
    private final String modernTagRaw;
    private final Component modernTag;
    private final String legacyTagRaw;
    private final Component legacyTag;
    private final NamedTextColor teamColor;
    private final Particle primaryParticle;
    private final Particle secondaryParticle;
    private final Particle crownParticle;
    private final Particle.DustOptions dustPrimary;
    private final Particle.DustOptions dustSecondary;
    private final Color backdropColor;
    private final boolean overheadEnabled;
    private final String shimmerTemplate;
    private final List<String> sparkleGlyphs;

    public TagPreset(
        String id,
        String displayName,
        String modernTagRaw,
        String legacyTagRaw,
        NamedTextColor teamColor,
        Particle primaryParticle,
        Particle secondaryParticle,
        Particle crownParticle,
        Color dustPrimaryColor,
        Color dustSecondaryColor,
        Color backdropColor,
        boolean overheadEnabled,
        String shimmerTemplate,
        List<String> sparkleGlyphs
    ) {
        this.id = sanitizeId(id);
        this.displayName = displayName == null || displayName.isBlank() ? this.id : displayName;
        this.modernTagRaw = modernTagRaw;
        this.modernTag = MINI_MESSAGE.deserialize(modernTagRaw);
        this.legacyTagRaw = legacyTagRaw;
        this.legacyTag = LEGACY.deserialize(legacyTagRaw);
        this.teamColor = teamColor != null ? teamColor : NamedTextColor.AQUA;
        this.primaryParticle = primaryParticle != null ? primaryParticle : Particle.SNOWFLAKE;
        this.secondaryParticle = secondaryParticle != null ? secondaryParticle : Particle.GLOW;
        this.crownParticle = crownParticle != null ? crownParticle : Particle.END_ROD;
        this.dustPrimary = new Particle.DustOptions(dustPrimaryColor != null ? dustPrimaryColor : Color.fromRGB(56, 189, 248), 0.85f);
        this.dustSecondary = new Particle.DustOptions(dustSecondaryColor != null ? dustSecondaryColor : Color.fromRGB(224, 248, 255), 0.78f);
        this.backdropColor = backdropColor != null ? backdropColor : Color.fromARGB(135, 8, 34, 68);
        this.overheadEnabled = overheadEnabled;
        this.shimmerTemplate = shimmerTemplate;
        this.sparkleGlyphs = (sparkleGlyphs == null || sparkleGlyphs.isEmpty()) ? DEFAULT_SPARKLES : List.copyOf(sparkleGlyphs);
    }

    public static TagPreset fromConfigSection(String id, ConfigurationSection section, TagPreset defaults) {
        if (section == null) {
            return defaults;
        }
        String displayName = section.getString("display-name", defaults.displayName());
        String modern = section.getString("tag-modern", defaults.modernTagRaw());
        String legacy = section.getString("tag-legacy-safe", defaults.legacyTagRaw());
        NamedTextColor color = resolveNamedColor(section.getString("team-color"), defaults.teamColor());
        Particle primary = resolveParticle(section.getString("primary-particle"), defaults.primaryParticle());
        Particle secondary = resolveParticle(section.getString("secondary-particle"), defaults.secondaryParticle());
        Particle crown = resolveParticle(section.getString("crown-particle"), defaults.crownParticle());
        Color dust1 = parseRgbHex(section.getString("dust-primary"), defaults.dustPrimary().getColor());
        Color dust2 = parseRgbHex(section.getString("dust-secondary"), defaults.dustSecondary().getColor());
        Color backdrop = parseArgbHex(section.getString("backdrop-argb"), defaults.backdropColor());
        boolean overhead = section.getBoolean("overhead-enabled", defaults.overheadEnabled());
        String shimmer = section.getString("shimmer-template", defaults.shimmerTemplate());
        List<String> sparkles = section.getStringList("sparkles");
        if (sparkles.isEmpty()) {
            sparkles = defaults.sparkleGlyphs();
        }
        return new TagPreset(id, displayName, modern, legacy, color, primary, secondary, crown, dust1, dust2, backdrop, overhead, shimmer, sparkles);
    }

    public String formatShimmerLine(double phase, int frameIndex, int totalFrames) {
        int bucketSize = Math.max(1, totalFrames / sparkleGlyphs.size());
        String sparkle = sparkleGlyphs.get((frameIndex / bucketSize) % sparkleGlyphs.size());
        return shimmerTemplate
            .replace("{phase}", String.format(Locale.ROOT, "%.3f", phase))
            .replace("{sparkle}", sparkle);
    }

    public TagPreset withTagStrings(String newModernRaw, String newLegacyRaw) {
        String resolvedModern = (newModernRaw == null || newModernRaw.isBlank()) ? this.modernTagRaw : newModernRaw;
        String resolvedLegacy = (newLegacyRaw == null || newLegacyRaw.isBlank()) ? this.legacyTagRaw : newLegacyRaw;
        return new TagPreset(
            this.id,
            this.displayName,
            resolvedModern,
            resolvedLegacy,
            this.teamColor,
            this.primaryParticle,
            this.secondaryParticle,
            this.crownParticle,
            this.dustPrimary.getColor(),
            this.dustSecondary.getColor(),
            this.backdropColor,
            this.overheadEnabled,
            this.shimmerTemplate,
            this.sparkleGlyphs
        );
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String modernTagRaw() {
        return modernTagRaw;
    }

    public Component modernTag() {
        return modernTag;
    }

    public String legacyTagRaw() {
        return legacyTagRaw;
    }

    public Component legacyTag() {
        return legacyTag;
    }

    public NamedTextColor teamColor() {
        return teamColor;
    }

    public Particle primaryParticle() {
        return primaryParticle;
    }

    public Particle secondaryParticle() {
        return secondaryParticle;
    }

    public Particle crownParticle() {
        return crownParticle;
    }

    public Particle.DustOptions dustPrimary() {
        return dustPrimary;
    }

    public Particle.DustOptions dustSecondary() {
        return dustSecondary;
    }

    public Color backdropColor() {
        return backdropColor;
    }

    public boolean overheadEnabled() {
        return overheadEnabled;
    }

    public String shimmerTemplate() {
        return shimmerTemplate;
    }

    public List<String> sparkleGlyphs() {
        return sparkleGlyphs;
    }

    public static String sanitizeId(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
    }

    public static Particle resolveParticle(String name, Particle fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        try {
            return Particle.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    public static NamedTextColor resolveNamedColor(String raw, NamedTextColor fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        NamedTextColor parsed = NamedTextColor.NAMES.value(raw.trim().toLowerCase(Locale.ROOT));
        return parsed != null ? parsed : fallback;
    }

    public static Color parseRgbHex(String raw, Color fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String clean = raw.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (clean.length() != 6) {
            return fallback;
        }
        try {
            return Color.fromRGB(Integer.parseInt(clean, 16));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public static Color parseArgbHex(String raw, Color fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String clean = raw.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (clean.length() != 8) {
            return fallback;
        }
        try {
            long argb = Long.parseLong(clean, 16);
            int a = (int) ((argb >>> 24) & 0xFF);
            int r = (int) ((argb >>> 16) & 0xFF);
            int g = (int) ((argb >>> 8) & 0xFF);
            int b = (int) (argb & 0xFF);
            return Color.fromARGB(a, r, g, b);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
