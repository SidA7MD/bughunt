package app.bughunt.classes.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Rows of {@code classes.classes} and {@code classes.class_memberships}. A class row is locked last, after any hunt
 * or quota row (docs/04-idempotency-and-concurrency.md section 3.1), and before its member count changes.
 */
@Repository
class ClassStore {

    private static final String CLASS_COLUMNS =
            "id, instructor_id, name, join_code, member_count, member_limit, created_at";
    private static final String MEMBERSHIP_COLUMNS = """
            m.id, m.class_id, m.learner_id, m.consent_to_share, m.joined_at, c.name AS class_name, c.instructor_id
            """;

    private final JdbcClient jdbc;

    ClassStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts the class unless its join code is taken; false lets the caller draw another code. */
    boolean insert(ClassRow row) {
        return jdbc.sql("""
                        INSERT INTO classes.classes
                            (id, instructor_id, name, join_code, member_count, member_limit, created_at)
                        VALUES (:id, :instructor, :name, :code, 0, :limit, :at)
                        ON CONFLICT (join_code) DO NOTHING
                        """)
                .param("id", row.id())
                .param("instructor", row.instructorId())
                .param("name", row.name())
                .param("code", row.joinCode())
                .param("limit", row.memberLimit())
                .param("at", Timestamp.from(row.createdAt()))
                .update() == 1;
    }

    Optional<ClassRow> find(UUID classId, UUID instructorId) {
        return jdbc.sql("SELECT " + CLASS_COLUMNS
                        + " FROM classes.classes WHERE id = :id AND instructor_id = :instructor")
                .param("id", classId)
                .param("instructor", instructorId)
                .query(ClassStore::classRow)
                .optional();
    }

    /** The class with this join code, locked for the rest of the transaction. */
    Optional<ClassRow> lockByCode(String joinCode) {
        return jdbc.sql("SELECT " + CLASS_COLUMNS + " FROM classes.classes WHERE join_code = :code FOR UPDATE")
                .param("code", joinCode)
                .query(ClassStore::classRow)
                .optional();
    }

    /** Newest first. */
    List<ClassRow> page(UUID instructorId, Position after, int limit) {
        String position = after == null ? "" : " AND (created_at, id) < (:afterTime, :afterId)";
        var statement = jdbc.sql("SELECT " + CLASS_COLUMNS + " FROM classes.classes WHERE instructor_id = :instructor"
                        + position + " ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("instructor", instructorId)
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("afterTime", Timestamp.from(after.at())).param("afterId", after.id());
        }
        return statement.query(ClassStore::classRow).list();
    }

    boolean isMember(UUID classId, UUID learnerId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM classes.class_memberships
                                       WHERE class_id = :class AND learner_id = :learner)
                        """)
                .param("class", classId)
                .param("learner", learnerId)
                .query(Boolean.class)
                .single();
    }

    void addMember(MembershipRow membership) {
        jdbc.sql("""
                        INSERT INTO classes.class_memberships (id, class_id, learner_id, consent_to_share, joined_at)
                        VALUES (:id, :class, :learner, :consent, :at)
                        """)
                .param("id", membership.id())
                .param("class", membership.classId())
                .param("learner", membership.learnerId())
                .param("consent", membership.consentToShare())
                .param("at", Timestamp.from(membership.joinedAt()))
                .update();
        countMembers(membership.classId(), 1);
    }

    /** The learner's membership, its class locked before the count changes. */
    Optional<MembershipRow> lockMembership(UUID membershipId, UUID learnerId) {
        Optional<UUID> classId = jdbc.sql("""
                        SELECT class_id FROM classes.class_memberships WHERE id = :id AND learner_id = :learner
                        """)
                .param("id", membershipId)
                .param("learner", learnerId)
                .query(UUID.class)
                .optional();
        classId.ifPresent(id -> jdbc.sql("SELECT id FROM classes.classes WHERE id = :id FOR UPDATE")
                .param("id", id).query(UUID.class).single());
        return classId.flatMap(id -> jdbc.sql("SELECT " + MEMBERSHIP_COLUMNS + """
                         FROM classes.class_memberships m JOIN classes.classes c ON c.id = m.class_id
                         WHERE m.id = :id AND m.learner_id = :learner
                        """)
                .param("id", membershipId)
                .param("learner", learnerId)
                .query(ClassStore::membership)
                .optional());
    }

    void removeMember(MembershipRow membership) {
        jdbc.sql("DELETE FROM classes.class_memberships WHERE id = :id").param("id", membership.id()).update();
        countMembers(membership.classId(), -1);
    }

    /** The learner's memberships, newest first. */
    List<MembershipRow> memberships(UUID learnerId, Position after, int limit) {
        String position = after == null ? "" : " AND (m.joined_at, m.id) < (:afterTime, :afterId)";
        var statement = jdbc.sql("SELECT " + MEMBERSHIP_COLUMNS + """
                         FROM classes.class_memberships m JOIN classes.classes c ON c.id = m.class_id
                         WHERE m.learner_id = :learner
                        """ + position + " ORDER BY m.joined_at DESC, m.id DESC LIMIT :limit")
                .param("learner", learnerId)
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("afterTime", Timestamp.from(after.at())).param("afterId", after.id());
        }
        return statement.query(ClassStore::membership).list();
    }

    /** The class's current members, consenting or not. */
    List<MembershipRow> members(UUID classId) {
        return jdbc.sql("SELECT " + MEMBERSHIP_COLUMNS + """
                         FROM classes.class_memberships m JOIN classes.classes c ON c.id = m.class_id
                         WHERE m.class_id = :class
                        """)
                .param("class", classId)
                .query(ClassStore::membership)
                .list();
    }

    /** BR-16: the account's memberships leave their classes; its own classes go with their memberships. */
    void deleteAccount(UUID accountId) {
        jdbc.sql("""
                        UPDATE classes.classes c SET member_count = member_count - 1
                        FROM classes.class_memberships m
                        WHERE m.class_id = c.id AND m.learner_id = :account AND c.instructor_id <> :account
                        """)
                .param("account", accountId)
                .update();
        jdbc.sql("DELETE FROM classes.class_memberships WHERE learner_id = :account")
                .param("account", accountId)
                .update();
        jdbc.sql("DELETE FROM classes.classes WHERE instructor_id = :account").param("account", accountId).update();
    }

    private void countMembers(UUID classId, int change) {
        jdbc.sql("UPDATE classes.classes SET member_count = member_count + :change, version = version + 1 WHERE id = :id")
                .param("change", change)
                .param("id", classId)
                .update();
    }

    private static ClassRow classRow(ResultSet rs, int row) throws SQLException {
        return new ClassRow(
                rs.getObject("id", UUID.class),
                rs.getObject("instructor_id", UUID.class),
                rs.getString("name"),
                rs.getString("join_code"),
                rs.getInt("member_count"),
                rs.getInt("member_limit"),
                rs.getTimestamp("created_at").toInstant());
    }

    private static MembershipRow membership(ResultSet rs, int row) throws SQLException {
        return new MembershipRow(
                rs.getObject("id", UUID.class),
                rs.getObject("class_id", UUID.class),
                rs.getObject("learner_id", UUID.class),
                rs.getBoolean("consent_to_share"),
                rs.getTimestamp("joined_at").toInstant(),
                rs.getString("class_name"),
                rs.getObject("instructor_id", UUID.class));
    }

    record ClassRow(UUID id, UUID instructorId, String name, String joinCode, int memberCount, int memberLimit,
            Instant createdAt) {
    }

    /** A membership with its class's name and instructor; both are null for a row being inserted. */
    record MembershipRow(UUID id, UUID classId, UUID learnerId, boolean consentToShare, Instant joinedAt,
            String className, UUID instructorId) {
    }

    /** Position in a newest-first list: creation or join time to the microsecond, then id. */
    record Position(Instant at, UUID id) {
    }
}
