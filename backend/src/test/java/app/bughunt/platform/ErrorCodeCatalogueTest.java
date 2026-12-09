package app.bughunt.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** The enum mirrors api/errors.yaml, the source of truth: same codes, order, status and meaning. */
class ErrorCodeCatalogueTest {

    private static final Path CATALOGUE = Path.of("..", "api", "errors.yaml");

    @Test
    @SuppressWarnings("unchecked")
    void enum_matches_the_error_catalogue_exactly() throws IOException {
        List<Map<String, Object>> entries;
        try (Reader reader = Files.newBufferedReader(CATALOGUE, StandardCharsets.UTF_8)) {
            entries = (List<Map<String, Object>>) new Yaml().<Map<String, Object>>load(reader).get("errors");
        }

        List<String> expected = entries.stream()
                .map(e -> e.get("code") + " " + e.get("status") + " " + e.get("meaning"))
                .toList();
        List<String> actual = Arrays.stream(ErrorCode.values())
                .map(c -> c.name() + " " + c.status() + " " + c.title())
                .toList();

        assertThat(actual).containsExactlyElementsOf(expected);
    }

    @Test
    void slug_is_the_code_in_kebab_case() {
        assertThat(ErrorCode.HUNT_VERSION_MISMATCH.slug()).isEqualTo("hunt-version-mismatch");
    }
}
