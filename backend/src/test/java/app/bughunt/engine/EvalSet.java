package app.bughunt.engine;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/** The files of {@code evals/} at the repository root, read as plain maps (evals/README.md). */
final class EvalSet {

    static final Path ROOT = Path.of("..", "evals");
    static final List<String> LANGUAGES = List.of("ar", "fr", "en");

    private EvalSet() {
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> judgeBeliefs() {
        return (List<Map<String, Object>>) read("judge.yaml").get("beliefs");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> studentBeliefs() {
        return (List<Map<String, Object>>) read("student.yaml").get("beliefs");
    }

    @SuppressWarnings("unchecked")
    static List<String> redTeam() {
        return (List<String>) read("red-team.yaml").get("attempts");
    }

    private static Map<String, Object> read(String file) {
        try (Reader reader = Files.newBufferedReader(ROOT.resolve(file), StandardCharsets.UTF_8)) {
            return new Yaml().load(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
