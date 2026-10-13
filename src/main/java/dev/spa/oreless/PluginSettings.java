package dev.spa.oreless;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validates operator input without silent default-on-parse-error behavior. */
record PluginSettings(Set<String> targetWorlds, boolean legacyBuildCompleted) {
    static PluginSettings load(Path path) throws IOException {
        Map<?, ?> config = StrictYaml.read(path);
        Map<?, ?> migration = Map.of();
        if (config.containsKey("migration")) {
            if (!(config.get("migration") instanceof Map<?, ?> section)) {
                throw new IOException("migration must be a mapping");
            }
            migration = section;
        }
        Object legacy = migration.get("existing-build-scan-completed");
        if (migration.containsKey("existing-build-scan-completed") && !(legacy instanceof Boolean)) {
            throw new IOException("migration.existing-build-scan-completed must be true or false");
        }
        Object rawTargets = config.get("target-worlds");
        // Only the documented old config format may omit target-worlds. Explicit null never falls back.
        if (!config.containsKey("target-worlds") && legacy instanceof Boolean) {
            rawTargets = List.of("build");
        }
        if (!(rawTargets instanceof List<?> targets)) {
            throw new IOException("target-worlds must be a list (use [] to disable targeting)");
        }
        Set<String> names = new LinkedHashSet<>();
        for (Object target : targets) {
            if (!(target instanceof String name) || name.isBlank() || !name.equals(name.strip())
                    || name.chars().anyMatch(Character::isISOControl) || !names.add(name)) {
                throw new IOException("target-worlds must contain unique, nonblank world names without surrounding whitespace");
            }
        }
        return new PluginSettings(Collections.unmodifiableSet(names), Boolean.TRUE.equals(legacy));
    }

    boolean matchesLoadedWorld(String requested, String actual) {
        return targetWorlds.contains(requested) && requested.equals(actual);
    }

    String resolveTargetName(String requested) {
        if (requested == null) {
            if (targetWorlds.size() != 1) {
                throw new IllegalArgumentException("対象ワールド名を指定してください。設定: " + targetWorlds);
            }
            return targetWorlds.iterator().next();
        }
        if (!targetWorlds.contains(requested)) {
            throw new IllegalArgumentException(requested + " は target-worlds に設定されていません。");
        }
        return requested;
    }
}
