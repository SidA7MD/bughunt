package app.bughunt.identity;

import java.util.List;
import java.util.UUID;

/**
 * Public interface of the Identity module: who receives the administrators' signals ({@code admin.*} events,
 * docs/06-realtime.md section 3).
 */
public interface Administrators {

    /** Ids of the ADMIN accounts that are not suspended. */
    List<UUID> active();
}
