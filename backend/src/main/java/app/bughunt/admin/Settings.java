package app.bughunt.admin;

/**
 * Public interface of the Admin module for the settings S-01 to S-09 (docs/modules/admin.md section 2).
 *
 * <p>Other modules read limits here, never from a constant. A hunt copies the values it needs when it is created,
 * so a later change never alters a running hunt.
 */
public interface Settings {

    GameSettings current();
}
