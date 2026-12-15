package app.bughunt.identity;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Public interface of the Identity module: the names accounts chose to show others (class membership, consenting
 * learners in a class report). Never the e-mail address.
 */
public interface DisplayNames {

    /** Display names of these accounts; an account without one, or unknown, is absent from the map. */
    Map<UUID, String> of(Collection<UUID> accountIds);
}
