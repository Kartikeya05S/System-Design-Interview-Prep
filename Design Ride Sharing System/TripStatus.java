/**
 * Trip lifecycle. Legal transitions:
 *   REQUESTED -> ASSIGNED -> IN_PROGRESS -> COMPLETED
 *   REQUESTED -> CANCELLED   (no driver found)
 */
public enum TripStatus {
    REQUESTED,
    ASSIGNED,
    IN_PROGRESS,
    COMPLETED,
    CANCELLED
}
