package dev.spa.oreless;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Separate machine-written state; operator configuration is never rewritten by a scan. */
final class MigrationStateStore {
    private final Path file;
    private final Map<UUID, WorldState> worlds;
    private boolean legacyBuildImportPending;

    private MigrationStateStore(Path file, Map<UUID, WorldState> worlds, boolean legacyBuildImportPending) {
        this.file = file;
        this.worlds = worlds;
        this.legacyBuildImportPending = legacyBuildImportPending;
    }

    static MigrationStateStore load(Path file, boolean legacyBuildCompleted) throws IOException {
        if (Files.notExists(file)) {
            MigrationStateStore created = new MigrationStateStore(file, new LinkedHashMap<>(), legacyBuildCompleted);
            created.save(created.worlds, created.legacyBuildImportPending);
            return created;
        }
        Map<?, ?> saved = StrictYaml.read(file);
        if (!Integer.valueOf(1).equals(saved.get("version"))
                || !(saved.get("legacy-build-import-pending") instanceof Boolean)
                || !(saved.get("worlds") instanceof Map<?, ?>)) {
            throw new IOException("Missing or invalid migration state fields");
        }
        Map<UUID, WorldState> worlds = new LinkedHashMap<>();
        Map<?, ?> entries = (Map<?, ?>) saved.get("worlds");
        for (Object rawKey : entries.keySet()) {
            if (!(rawKey instanceof String key)) {
                throw new IOException("Invalid world UUID in migration state: " + rawKey);
            }
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
                if (!uuid.toString().equals(key)) {
                    throw new IllegalArgumentException("Noncanonical UUID");
                }
            } catch (IllegalArgumentException exception) {
                throw new IOException("Invalid world UUID in migration state: " + key, exception);
            }
            if (!(entries.get(key) instanceof Map<?, ?> entry)
                    || !(entry.get("world-name") instanceof String name) || name.isBlank()
                    || !(entry.get("completed") instanceof Boolean completed)) {
                throw new IOException("Invalid state for world " + key);
            }
            worlds.put(uuid, new WorldState(name, completed));
        }
        return new MigrationStateStore(file, worlds, (Boolean) saved.get("legacy-build-import-pending"));
    }

    boolean completed(UUID uuid) {
        WorldState state = worlds.get(uuid);
        return state != null && state.completed();
    }

    /** Consume the old build-only flag once, even when build first loads after startup. */
    void importLegacyBuild(UUID uuid, String name) throws IOException {
        if (!legacyBuildImportPending || !name.equals("build")) {
            return;
        }
        Map<UUID, WorldState> candidate = new LinkedHashMap<>(worlds);
        candidate.putIfAbsent(uuid, new WorldState(name, true));
        save(candidate, false);
        worlds.clear();
        worlds.putAll(candidate);
        legacyBuildImportPending = false;
    }

    void setCompleted(UUID uuid, String name, boolean completed) throws IOException {
        Map<UUID, WorldState> candidate = new LinkedHashMap<>(worlds);
        candidate.put(uuid, new WorldState(name, completed));
        save(candidate, legacyBuildImportPending);
        worlds.clear();
        worlds.putAll(candidate);
    }

    private void save(Map<UUID, WorldState> candidate, boolean pending) throws IOException {
        YamlConfiguration saved = new YamlConfiguration();
        saved.set("version", 1);
        saved.set("legacy-build-import-pending", pending);
        ConfigurationSection section = saved.createSection("worlds");
        for (Map.Entry<UUID, WorldState> entry : candidate.entrySet()) {
            ConfigurationSection world = section.createSection(entry.getKey().toString());
            world.set("world-name", entry.getValue().name());
            world.set("completed", entry.getValue().completed());
        }
        AtomicFiles.write(file, saved.saveToString());
    }

    private record WorldState(String name, boolean completed) {
    }
}
