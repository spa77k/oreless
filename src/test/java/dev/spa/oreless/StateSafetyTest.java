package dev.spa.oreless;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StateSafetyTest {
    @TempDir Path temporary;

    @Test
    void readsMultipleExactWorldNames() throws Exception {
        PluginSettings settings = settings("target-worlds: [build, Creative]\n");
        assertEquals(Set.of("build", "Creative"), settings.targetWorlds());
        assertFalse(settings.legacyBuildCompleted());
        assertThrows(UnsupportedOperationException.class, () -> settings.targetWorlds().add("other"));
    }

    @Test
    void emptyTargetListExplicitlyDisablesTargeting() throws Exception {
        assertTrue(settings("target-worlds: []\n").targetWorlds().isEmpty());
    }

    @Test
    void recognizesOnlyTheDocumentedLegacyConfig() throws Exception {
        PluginSettings settings = settings("migration:\n  existing-build-scan-completed: true\n");
        assertEquals(Set.of("build"), settings.targetWorlds());
        assertTrue(settings.legacyBuildCompleted());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "target-worlds: build", "target-worlds: null", "target-worlds: [build, build]",
            "target-worlds: [123]", "target-worlds: ['']", "target-worlds: [' build']",
            "target-worlds: ['build ']", "target-worlds: [build", "target-worlds: [build]\nmigration: true",
            "migration:\n  existing-build-scan-completed: 'false'", "target-worlds: [true]"
    })
    void rejectsInvalidOrAmbiguousConfiguration(String yaml) {
        assertThrows(IOException.class, () -> settings(yaml));
    }

    @Test
    void actualLoadedWorldNameMustMatchExactly() throws Exception {
        PluginSettings settings = settings("target-worlds: [BUILD, creative]");
        assertTrue(settings.matchesLoadedWorld("BUILD", "BUILD"));
        assertFalse(settings.matchesLoadedWorld("BUILD", "build"));
        assertFalse(settings.matchesLoadedWorld("resource", "resource"));
    }

    @Test
    void omittedWorldResolvesOnlyWhenExactlyOneIsConfigured() throws Exception {
        assertEquals("build", settings("target-worlds: [build]").resolveTargetName(null));
        assertThrows(IllegalArgumentException.class,
                () -> settings("target-worlds: [build, creative]").resolveTargetName(null));
        assertThrows(IllegalArgumentException.class,
                () -> settings("target-worlds: []").resolveTargetName(null));
    }

    @Test
    void explicitWorldMustMatchOneConfiguredNameExactly() throws Exception {
        PluginSettings settings = settings("target-worlds: [build, Creative]");
        assertEquals("Creative", settings.resolveTargetName("Creative"));
        assertThrows(IllegalArgumentException.class, () -> settings.resolveTargetName("creative"));
        assertThrows(IllegalArgumentException.class, () -> settings.resolveTargetName("resource"));
        assertThrows(IllegalArgumentException.class, () -> settings.resolveTargetName("*"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "target-worlds: null\nmigration:\n  existing-build-scan-completed: true",
            "target-worlds: [build]\ntarget-worlds: [creative]",
            "target-worlds: [build]\nmigration:\n  existing-build-scan-completed: false\n  existing-build-scan-completed: true"
    })
    void ambiguousYamlNeverBroadensTargeting(String yaml) {
        assertThrows(IOException.class, () -> settings(yaml));
    }

    @Test
    void missingConfigFailsClosed() {
        assertThrows(IOException.class, () -> PluginSettings.load(temporary.resolve("missing.yml")));
    }

    @Test
    void completionIsPerUuidAndSurvivesReload() throws Exception {
        Path path = temporary.resolve("state.yml");
        MigrationStateStore state = MigrationStateStore.load(path, false);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        state.setCompleted(first, "build", true);
        assertTrue(state.completed(first));
        assertFalse(state.completed(second));
        MigrationStateStore reloaded = MigrationStateStore.load(path, false);
        assertTrue(reloaded.completed(first));
        assertFalse(reloaded.completed(second));
        reloaded.setCompleted(first, "renamed", false);
        assertFalse(MigrationStateStore.load(path, false).completed(first));
    }

    @Test
    void importsLegacyCompletionForBuildExactlyOnce() throws Exception {
        Path path = temporary.resolve("state.yml");
        MigrationStateStore state = MigrationStateStore.load(path, true);
        UUID other = UUID.randomUUID(), originalBuild = UUID.randomUUID(), replacementBuild = UUID.randomUUID();
        state.importLegacyBuild(other, "creative");
        assertFalse(state.completed(other));
        state.importLegacyBuild(originalBuild, "build");
        assertTrue(state.completed(originalBuild));
        MigrationStateStore reloaded = MigrationStateStore.load(path, true);
        reloaded.importLegacyBuild(replacementBuild, "build");
        assertFalse(reloaded.completed(replacementBuild));
        assertTrue(reloaded.completed(originalBuild));
    }

    @Test
    void legacyImportDoesNotOverrideExplicitPerWorldIncompleteState() throws Exception {
        MigrationStateStore state = MigrationStateStore.load(temporary.resolve("state.yml"), true);
        UUID world = UUID.randomUUID();
        state.setCompleted(world, "build", false);
        state.importLegacyBuild(world, "build");
        assertFalse(state.completed(world));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "version: 2\nlegacy-build-import-pending: false\nworlds: {}",
            "version: 1\nlegacy-build-import-pending: 'false'\nworlds: {}",
            "version: 1\nlegacy-build-import-pending: false\nworlds: []",
            "version: 1\nlegacy-build-import-pending: false\nworlds:\n  invalid: {}",
            "worlds: [", "version: 1\nversion: 1\nlegacy-build-import-pending: false\nworlds: {}"
    })
    void rejectsMalformedStateRatherThanAssumingUnscanned(String yaml) throws Exception {
        Path path = temporary.resolve("state.yml");
        Files.writeString(path, yaml);
        assertThrows(IOException.class, () -> MigrationStateStore.load(path, false));
        assertEquals(yaml, Files.readString(path));
    }

    @Test
    void stateEntryRequiresBooleanCompletion() throws Exception {
        Path path = temporary.resolve("state.yml");
        Files.writeString(path, "version: 1\nlegacy-build-import-pending: false\nworlds:\n  " + UUID.randomUUID()
                + ":\n    world-name: build\n    completed: 'false'\n");
        assertThrows(IOException.class, () -> MigrationStateStore.load(path, false));
    }

    @Test
    void failedStateWriteDoesNotChangeInMemoryCompletion() throws Exception {
        Path parent = temporary.resolve("state-directory");
        Path path = parent.resolve("state.yml");
        MigrationStateStore state = MigrationStateStore.load(path, false);
        UUID world = UUID.randomUUID();
        Files.delete(path);
        Files.delete(parent);
        Files.writeString(parent, "not a directory");
        assertThrows(IOException.class, () -> state.setCompleted(world, "build", true));
        assertFalse(state.completed(world));
    }

    @Test
    void atomicWriteReplacesWholeFileAndCleansTemporaryFiles() throws Exception {
        Path path = temporary.resolve("state.yml");
        AtomicFiles.write(path, "old longer content");
        AtomicFiles.write(path, "新しい");
        assertEquals("新しい", Files.readString(path));
        try (var files = Files.list(temporary)) { assertEquals(1, files.count()); }
    }

    @Test
    void backedUpStateCanBeRestoredWithoutImportingLegacyAgain() throws Exception {
        Path path = temporary.resolve("state.yml");
        Path backup = temporary.resolve("state.backup.yml");
        UUID build = UUID.randomUUID(), replacementBuild = UUID.randomUUID();
        MigrationStateStore state = MigrationStateStore.load(path, true);
        state.importLegacyBuild(build, "build");
        Files.copy(path, backup);
        state.setCompleted(build, "build", false);
        assertFalse(MigrationStateStore.load(path, true).completed(build));
        Files.copy(backup, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        MigrationStateStore restored = MigrationStateStore.load(path, true);
        assertTrue(restored.completed(build));
        restored.importLegacyBuild(replacementBuild, "build");
        assertFalse(restored.completed(replacementBuild));
    }

    @Test
    void failedAtomicReplacementPreservesExistingDestinationAndCleansTemporaryFile() throws Exception {
        Path destination = temporary.resolve("occupied");
        Files.createDirectory(destination);
        Files.writeString(destination.resolve("keep.txt"), "keep");
        assertThrows(IOException.class, () -> AtomicFiles.write(destination, "replacement"));
        assertEquals("keep", Files.readString(destination.resolve("keep.txt")));
        try (var files = Files.list(temporary)) { assertEquals(1, files.count()); }
    }

    private PluginSettings settings(String yaml) throws Exception {
        Path path = temporary.resolve("config.yml");
        Files.writeString(path, yaml);
        return PluginSettings.load(path);
    }
}
