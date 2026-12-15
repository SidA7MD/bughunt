package app.bughunt.classes;

import java.util.UUID;

/** Public interface of the Classes module for the Game module: may a learner start a CLASS hunt in this class? */
public interface ClassMemberships {

    /** True when the learner is a member of this class now. */
    boolean isMember(UUID classId, UUID learnerId);
}
