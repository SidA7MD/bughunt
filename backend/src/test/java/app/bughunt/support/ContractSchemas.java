package app.bughunt.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a response body against a schema of {@code api/openapi.yaml}, the source of truth (method/tests.md section 3).
 *
 * <p>Covers what the contract uses for responses: {@code $ref}, types, required and closed properties, enums,
 * patterns, lengths, bounds, array sizes and uniqueness, uuid format. Responses must also carry every property of
 * the schema (docs/01-conventions.md section 5: no key is ever omitted).
 */
public final class ContractSchemas {

    private static final Path CONTRACT = Path.of("..", "api", "openapi.yaml");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static Map<String, Object> schemas;

    private ContractSchemas() {
    }

    public static void assertMatches(String schemaName, String body) {
        List<String> violations = new ArrayList<>();
        check(schema(schemaName), JSON.readTree(body), "$", violations);
        assertThat(violations).as("Response against schema " + schemaName).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static synchronized Map<String, Object> schema(String name) {
        if (schemas == null) {
            try (Reader reader = Files.newBufferedReader(CONTRACT, StandardCharsets.UTF_8)) {
                Map<String, Object> contract = new Yaml().load(reader);
                schemas = (Map<String, Object>) ((Map<String, Object>) contract.get("components")).get("schemas");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        Map<String, Object> schema = (Map<String, Object>) schemas.get(name);
        assertThat(schema).as("Schema " + name + " in the contract").isNotNull();
        return schema;
    }

    @SuppressWarnings("unchecked")
    private static void check(Map<String, Object> schema, JsonNode node, String path, List<String> violations) {
        if (schema.containsKey("$ref")) {
            String ref = (String) schema.get("$ref");
            check(schema(ref.substring(ref.lastIndexOf('/') + 1)), node, path, violations);
            return;
        }
        Object type = schema.get("type");
        if (type instanceof List<?> types) {
            if (node.isNull() && types.contains("null")) {
                return;
            }
            type = types.stream().filter(t -> !"null".equals(t)).findFirst().orElse(null);
        }
        if (type == null) {
            return;
        }
        switch ((String) type) {
            case "object" -> checkObject(schema, node, path, violations);
            case "array" -> checkArray(schema, node, path, violations);
            case "string" -> checkString(schema, node, path, violations);
            case "integer" -> checkInteger(schema, node, path, violations);
            case "boolean" -> {
                if (!node.isBoolean()) {
                    violations.add(path + " is not a boolean");
                }
            }
            default -> violations.add(path + " has unsupported schema type " + type);
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkObject(Map<String, Object> schema, JsonNode node, String path, List<String> violations) {
        if (!node.isObject()) {
            violations.add(path + " is not an object");
            return;
        }
        Map<String, Object> properties = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
        Set<String> present = new HashSet<>(node.propertyNames());
        for (String property : properties.keySet()) {
            if (!present.contains(property)) {
                violations.add(path + "." + property + " is missing");
            } else {
                check((Map<String, Object>) properties.get(property), node.get(property), path + "." + property,
                        violations);
            }
        }
        if (Boolean.FALSE.equals(schema.get("additionalProperties"))) {
            for (String name : present) {
                if (!properties.containsKey(name)) {
                    violations.add(path + "." + name + " is not in the schema");
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkArray(Map<String, Object> schema, JsonNode node, String path, List<String> violations) {
        if (!node.isArray()) {
            violations.add(path + " is not an array");
            return;
        }
        bound(schema, "minItems", node.size(), true, path, violations);
        bound(schema, "maxItems", node.size(), false, path, violations);
        if (Boolean.TRUE.equals(schema.get("uniqueItems"))) {
            Set<JsonNode> seen = new HashSet<>();
            node.forEach(item -> {
                if (!seen.add(item)) {
                    violations.add(path + " has a duplicate item");
                }
            });
        }
        Map<String, Object> items = (Map<String, Object>) schema.get("items");
        for (int i = 0; i < node.size(); i++) {
            check(items, node.get(i), path + "[" + i + "]", violations);
        }
    }

    private static void checkString(Map<String, Object> schema, JsonNode node, String path, List<String> violations) {
        if (!node.isString()) {
            violations.add(path + " is not a string");
            return;
        }
        String value = node.asString();
        int length = value.codePointCount(0, value.length());
        bound(schema, "minLength", length, true, path, violations);
        bound(schema, "maxLength", length, false, path, violations);
        if (schema.get("enum") instanceof List<?> values && !values.contains(value)) {
            violations.add(path + " is not one of " + values);
        }
        if (schema.get("pattern") instanceof String pattern && !Pattern.compile(pattern).matcher(value).find()) {
            violations.add(path + " does not match " + pattern);
        }
        if ("uuid".equals(schema.get("format"))) {
            try {
                UUID.fromString(value);
            } catch (IllegalArgumentException e) {
                violations.add(path + " is not a uuid");
            }
        }
    }

    private static void checkInteger(Map<String, Object> schema, JsonNode node, String path, List<String> violations) {
        if (!node.isIntegralNumber()) {
            violations.add(path + " is not an integer");
            return;
        }
        bound(schema, "minimum", node.asLong(), true, path, violations);
        bound(schema, "maximum", node.asLong(), false, path, violations);
    }

    private static void bound(Map<String, Object> schema, String keyword, long value, boolean lower, String path,
            List<String> violations) {
        if (schema.get(keyword) instanceof Number limit
                && (lower ? value < limit.longValue() : value > limit.longValue())) {
            violations.add(path + " breaks " + keyword + " " + limit);
        }
    }
}
