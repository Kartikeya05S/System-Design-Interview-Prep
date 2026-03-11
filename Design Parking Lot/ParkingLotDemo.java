import java.util.Map;

class ParkingLotDemo {
    public static void main(String[] args) throws InterruptedException {
        ParkingLot parkingLot = new ParkingLot();

        ParkingFloor floor1 = new ParkingFloor(1);
        floor1.addSpot(new ParkingSpot("1-S1", SpotSize.SMALL));
        floor1.addSpot(new ParkingSpot("1-M1", SpotSize.MEDIUM));
        floor1.addSpot(new ParkingSpot("1-M2", SpotSize.MEDIUM));
        floor1.addSpot(new ParkingSpot("1-L1", SpotSize.LARGE));

        ParkingFloor floor2 = new ParkingFloor(2);
        floor2.addSpot(new ParkingSpot("2-S1", SpotSize.SMALL));
        floor2.addSpot(new ParkingSpot("2-M1", SpotSize.MEDIUM));
        floor2.addSpot(new ParkingSpot("2-L1", SpotSize.LARGE));

        parkingLot.addFloor(floor1);
        parkingLot.addFloor(floor2);

        PricingStrategy pricing = new VehicleTypePricing(10.0, 20.0, 40.0);
        ParkingService service = new ParkingService(parkingLot, pricing);

        Vehicle bike = new Vehicle("BIKE-123", VehicleType.BIKE);
        Vehicle car = new Vehicle("CAR-456", VehicleType.CAR);
        Vehicle truck = new Vehicle("TRUCK-999", VehicleType.TRUCK);

        ParkingTicket bikeTicket = service.enter(bike);
        ParkingTicket carTicket = service.enter(car);
        ParkingTicket truckTicket = service.enter(truck);

        System.out.println("Bike ticket: " + bikeTicket.getTicketId() + " spot=" + bikeTicket.getSpot().getSpotId());
        System.out.println("Car ticket: " + carTicket.getTicketId() + " spot=" + carTicket.getSpot().getSpotId());
        System.out.println("Truck ticket: " + truckTicket.getTicketId() + " spot=" + truckTicket.getSpot().getSpotId());

        System.out.println("\nAvailability after entry:");
        printAvailability(service.getAvailability());

        Thread.sleep(1200);

        ParkingTicket closedBike = service.exit(bikeTicket.getTicketId());
        ParkingTicket closedCar = service.exit(carTicket.getTicketId());

        System.out.println("\nExit summary:");
        System.out.println("Bike fee: " + closedBike.getFee() + " duration=" + closedBike.getDurationMinutes() + " mins");
        System.out.println("Car fee: " + closedCar.getFee() + " duration=" + closedCar.getDurationMinutes() + " mins");

        System.out.println("\nAvailability after exit:");
        printAvailability(service.getAvailability());
    }

    private static void printAvailability(Map<Integer, Map<SpotSize, Integer>> availability) {
        for (Map.Entry<Integer, Map<SpotSize, Integer>> floorEntry : availability.entrySet()) {
            System.out.println("Floor " + floorEntry.getKey() + " -> " + floorEntry.getValue());
        }
    }
}
