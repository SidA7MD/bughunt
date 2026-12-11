package app.bughunt.engine;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Prompt templates from {@code prompts/} at the repository root (system design section 7.2), packaged on the
 * classpath. A template names its values as {@code {{name}}}; rendering fails if one is missing.
 */
@Component
class Prompts {

    static final String STUDENT = "student.v1";
    static final String GUARD = "leak-guard.v1";
    static final String JUDGE_DIAGNOSIS = "judge-diagnosis.v1";
    static final String JUDGE_CORRECTION = "judge-correction.v1";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z_]+)}}");

    private final Map<String, String> templates;

    Prompts() {
        this.templates = Map.of(
                STUDENT, load(STUDENT),
                GUARD, load(GUARD),
                JUDGE_DIAGNOSIS, load(JUDGE_DIAGNOSIS),
                JUDGE_CORRECTION, load(JUDGE_CORRECTION));
    }

    String render(String name, Map<String, String> values) {
        String template = templates.get(name);
        if (template == null) {
            throw new IllegalArgumentException("Unknown prompt " + name);
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException("Prompt " + name + " needs a value for " + matcher.group(1));
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String load(String name) {
        try (InputStream in = new ClassPathResource("prompts/" + name + ".md").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Prompt missing from the classpath: " + name, e);
        }
    }
}
