package app.bughunt.realtime;

/** Signal types of the contract ({@code EventType}, docs/06-realtime.md section 3). A signal never carries content. */
public enum EventType {
    TURN_COMPLETED("turn.completed"),
    TURN_FAILED("turn.failed"),
    DIAGNOSIS_EVALUATED("diagnosis.evaluated"),
    HUNT_RESOLVED("hunt.resolved"),
    HUNT_EXPIRED("hunt.expired"),
    REPORT_UPDATED("report.updated"),
    MISCONCEPTION_REVIEW_DECIDED("misconception.review_decided"),
    CLASS_MEMBER_JOINED("class.member_joined"),
    ADMIN_REVIEW_SUBMITTED("admin.review_submitted"),
    ADMIN_TURN_FLAGGED("admin.turn_flagged");

    private final String wire;

    EventType(String wire) {
        this.wire = wire;
    }

    /** The name sent as the SSE {@code event} and the {@code type} field. */
    public String wire() {
        return wire;
    }
}
