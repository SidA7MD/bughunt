package app.bughunt;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** System design section 5.3: module boundaries are declared and checked in CI. */
class ModularityTests {

    @Test
    void modules_respect_their_boundaries() {
        ApplicationModules.of(BugHuntApplication.class).verify();
    }
}
