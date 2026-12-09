package app.bughunt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Bug Hunt backend: one deployable, modules with checked boundaries (ADR 0009). Each direct sub-package of
 * {@code app.bughunt} is a module (system design section 5.2); {@code ModularityTests} verifies the boundaries.
 */
@SpringBootApplication
public class BugHuntApplication {

    public static void main(String[] args) {
        SpringApplication.run(BugHuntApplication.class, args);
    }
}
