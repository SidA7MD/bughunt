package app.bughunt;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.support.IntegrationTest;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

/**
 * Server routes and the contract agree (docs/07-security.md, API5 and API9): every {@code /v1} route is a contract
 * operation with an {@link Access} rule equal to its {@code x-roles}, and every operation of a built phase that is
 * not deprecated is served.
 */
@IntegrationTest
class ContractRoutesTest {

    /** Highest phase built so far (method/phases.md). */
    private static final int BUILT_PHASE = 2;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mapping;

    private Map<String, Operation> contract;
    private Map<String, HandlerMethod> server;

    @BeforeEach
    void read() throws IOException {
        contract = contractOperations();
        server = new TreeMap<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
            for (String path : entry.getKey().getPatternValues()) {
                if (path.startsWith("/v1/")) {
                    entry.getKey().getMethodsCondition().getMethods()
                            .forEach(method -> server.put(method.name() + " " + path, entry.getValue()));
                }
            }
        }
    }

    @Test
    void serves_no_route_outside_the_contract() {
        assertThat(server.keySet()).isSubsetOf(contract.keySet());
    }

    @Test
    void gives_every_route_the_access_rule_of_the_contract() {
        server.forEach((route, handler) -> {
            Access access = handler.getMethodAnnotation(Access.class);
            assertThat(access).as("@Access on " + route).isNotNull();
            Set<String> rule = Arrays.stream(access.value()).map(Audience::name).collect(Collectors.toSet());
            assertThat(rule).as("x-roles of " + route).isEqualTo(contract.get(route).roles());
        });
    }

    @Test
    void serves_every_operation_of_the_built_phases() {
        Set<String> expected = contract.entrySet().stream()
                .filter(e -> e.getValue().phase() <= BUILT_PHASE && !e.getValue().deprecated())
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(server.keySet()).containsAll(expected);
    }

    @Test
    void never_serves_a_deprecated_operation() {
        contract.forEach((route, operation) -> {
            if (operation.deprecated()) {
                assertThat(server).as(route + " is deprecated (ADR 0013)").doesNotContainKey(route);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Operation> contractOperations() throws IOException {
        Map<String, Object> document;
        try (Reader reader = Files.newBufferedReader(Path.of("..", "api", "openapi.yaml"), StandardCharsets.UTF_8)) {
            document = new Yaml().load(reader);
        }
        Map<String, Operation> operations = new TreeMap<>();
        Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) document.get("paths");
        paths.forEach((path, methods) -> methods.forEach((method, value) -> {
            if (value instanceof Map<?, ?> operation && operation.containsKey("operationId")) {
                Map<String, Object> op = (Map<String, Object>) operation;
                operations.put(method.toUpperCase() + " " + path, new Operation(
                        Set.copyOf((List<String>) op.get("x-roles")),
                        ((Number) op.get("x-phase")).intValue(),
                        Boolean.TRUE.equals(op.get("deprecated"))));
            }
        }));
        return operations;
    }

    private record Operation(Set<String> roles, int phase, boolean deprecated) {
    }
}
