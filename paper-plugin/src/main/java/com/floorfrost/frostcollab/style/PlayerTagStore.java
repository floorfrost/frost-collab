package com.floorfrost.frostcollab.style;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Persistent store (plugins/FrostCollab/players.yml) for per-player custom tags and self-effect pause states.
 */
public final class PlayerTagStore {
    public record PlayerRecord(
        String username,
        String preset,
        String extraTag,
        boolean alwaysActive,
        boolean effectsPaused
    ) {
        public boolean hasAssignedStyle() {
            return (preset != null && !preset.isBlank()) || (extraTag != null && !extraTag.isBlank());
        }

        public boolean isEmpty() {
            return !hasAssignedStyle() && !effectsPaused;
        }
    }

    private final File file;
    private final Logger logger;
    private final Map<String, PlayerRecord> records = new ConcurrentHashMap<>();

    public PlayerTagStore(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "players.yml");
        this.logger = logger;
    }

    public synchronized void load(FileConfiguration mainConfig) {
        records.clear();
        boolean fileExisted = file.exists();

        if (fileExisted) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection root = yaml.getConfigurationSection("players");
            if (root != null) {
                for (String key : root.getKeys(false)) {
                    ConfigurationSection entry = root.getConfigurationSection(key);
                    if (entry == null) {
                        continue;
                    }
                    String normalized = normalizeName(entry.getString("username", key));
                    if (normalized.isEmpty()) {
                        continue;
                    }
                    records.put(normalized, new PlayerRecord(
                        entry.getString("username", key),
                        TagPreset.sanitizeId(entry.getString("preset", "")),
                        TagPreset.sanitizeId(entry.getString("extra-tag", "")),
                        entry.getBoolean("always-active", true),
                        entry.getBoolean("effects-paused", false)
                    ));
                }
            }
        }

        // Seed default player profiles (e.g., D4RKANI) on first setup or when newly added in config.yml
        boolean addedSeed = false;
        ConfigurationSection configPlayers = mainConfig.getConfigurationSection("players");
        if (configPlayers != null) {
            for (String key : configPlayers.getKeys(false)) {
                String normalized = normalizeName(key);
                if (normalized.isEmpty() || records.containsKey(normalized)) {
                    continue;
                }
                ConfigurationSection entry = configPlayers.getConfigurationSection(key);
                if (entry == null) {
                    continue;
                }
                records.put(normalized, new PlayerRecord(
                    key,
                    TagPreset.sanitizeId(entry.getString("preset", "")),
                    TagPreset.sanitizeId(entry.getString("extra-tag", "")),
                    entry.getBoolean("always-active", true),
                    false
                ));
                addedSeed = true;
            }
        }

        if (!fileExisted || addedSeed) {
            saveLocked();
        }
    }

    public PlayerRecord get(String username) {
        String key = normalizeName(username);
        return key.isEmpty() ? null : records.get(key);
    }

    public Map<String, PlayerRecord> snapshot() {
        return Collections.unmodifiableMap(records);
    }

    public boolean isEffectsPaused(String username) {
        PlayerRecord rec = get(username);
        return rec != null && rec.effectsPaused();
    }

    public synchronized PlayerRecord assignTag(String username, String preset, String extraTag, boolean alwaysActive) {
        String key = normalizeName(username);
        if (key.isEmpty()) {
            return null;
        }
        PlayerRecord existing = records.get(key);
        boolean paused = existing != null && existing.effectsPaused();
        PlayerRecord updated = new PlayerRecord(
            username,
            TagPreset.sanitizeId(preset),
            TagPreset.sanitizeId(extraTag),
            alwaysActive,
            paused
        );
        putOrRemoveAndSave(key, updated);
        return updated;
    }

    public synchronized PlayerRecord updateExtraTag(String username, String extraTag) {
        String key = normalizeName(username);
        if (key.isEmpty()) {
            return null;
        }
        PlayerRecord existing = records.get(key);
        String cleanExtra = TagPreset.sanitizeId(extraTag);
        String basePreset = existing != null && !existing.preset().isEmpty() ? existing.preset() : "";
        boolean alwaysActive = existing == null || existing.alwaysActive() || !cleanExtra.isEmpty();
        boolean paused = existing != null && existing.effectsPaused();
        PlayerRecord updated = new PlayerRecord(username, basePreset, cleanExtra, alwaysActive, paused);
        putOrRemoveAndSave(key, updated);
        return updated;
    }

    public synchronized boolean clearTag(String username) {
        String key = normalizeName(username);
        if (key.isEmpty()) {
            return false;
        }
        PlayerRecord existing = records.get(key);
        if (existing == null || !existing.hasAssignedStyle()) {
            return false;
        }
        PlayerRecord updated = new PlayerRecord(existing.username(), "", "", false, existing.effectsPaused());
        putOrRemoveAndSave(key, updated);
        return true;
    }

    public synchronized boolean setEffectsPaused(String username, boolean paused) {
        String key = normalizeName(username);
        if (key.isEmpty()) {
            return false;
        }
        PlayerRecord existing = records.get(key);
        PlayerRecord updated = existing != null
            ? new PlayerRecord(existing.username(), existing.preset(), existing.extraTag(), existing.alwaysActive(), paused)
            : new PlayerRecord(username, "", "", false, paused);
        putOrRemoveAndSave(key, updated);
        return paused;
    }

    private void putOrRemoveAndSave(String key, PlayerRecord record) {
        if (record.isEmpty()) {
            records.remove(key);
        } else {
            records.put(key, record);
        }
        saveLocked();
    }

    private void saveLocked() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<String, PlayerRecord> entry : records.entrySet()) {
            PlayerRecord rec = entry.getValue();
            String base = "players." + entry.getKey();
            yaml.set(base + ".username", rec.username());
            if (!rec.preset().isEmpty()) {
                yaml.set(base + ".preset", rec.preset());
            }
            if (!rec.extraTag().isEmpty()) {
                yaml.set(base + ".extra-tag", rec.extraTag());
            }
            yaml.set(base + ".always-active", rec.alwaysActive());
            if (rec.effectsPaused()) {
                yaml.set(base + ".effects-paused", true);
            }
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            yaml.save(file);
        } catch (IOException ex) {
            logger.warning("Failed to save FrostCollab players.yml: " + ex.getMessage());
        }
    }

    private static String normalizeName(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}
