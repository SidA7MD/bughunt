package app.bughunt.realtime;

/** Resource a signal points to, reloaded by the client through REST ({@code ResourceType} of the contract). */
public enum ResourceType {
    HUNT,
    TURN,
    DIAGNOSIS,
    REPORT,
    MISCONCEPTION,
    CLASS,
    TURN_FLAG
}
