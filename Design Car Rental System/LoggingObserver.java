class LoggingObserver implements RentalObserver {

    @Override
    public void onReservationCreated(Reservation reservation) {
        System.out.println("  [NOTIFY] Reservation " + reservation.getId()
                + " created for " + reservation.getCustomer().getName()
                + " (" + reservation.getVehicleType().getDisplayName() + ")");
    }

    @Override
    public void onVehiclePickedUp(Reservation reservation) {
        System.out.println("  [NOTIFY] Vehicle " + reservation.getAssignedVehicle().getLicensePlate()
                + " picked up by " + reservation.getCustomer().getName());
    }

    @Override
    public void onVehicleReturned(Reservation reservation) {
        System.out.println("  [NOTIFY] Vehicle " + reservation.getAssignedVehicle().getLicensePlate()
                + " returned at " + reservation.getReturnLocation().getName()
                + " — Total: $" + String.format("%.2f", reservation.getTotalCost()));
    }
}
