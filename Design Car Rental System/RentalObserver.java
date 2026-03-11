/**
 * Observer Pattern — get notified on rental lifecycle events
 * without coupling the service to notification logic.
 */
interface RentalObserver {
    void onReservationCreated(Reservation reservation);
    void onVehiclePickedUp(Reservation reservation);
    void onVehicleReturned(Reservation reservation);
}
