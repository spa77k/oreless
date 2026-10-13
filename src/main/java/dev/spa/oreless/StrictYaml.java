package dev.spa.oreless;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Rejects missing, malformed and duplicate-key YAML instead of silently using defaults. */
final class StrictYaml {
    private StrictYaml() {
    }

    static Map<?, ?> read(Path path) throws IOException {
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IOException("Missing or unreadable YAML file: " + path);
        }
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Object value = new Yaml(new SafeConstructor(options)).load(reader);
            if (!(value instanceof Map<?, ?> mapping)) {
                throw new IOException("YAML root must be a mapping: " + path);
            }
            return mapping;
        } catch (YAMLException exception) {
            throw new IOException("Invalid YAML: " + path, exception);
        }
    }
}
