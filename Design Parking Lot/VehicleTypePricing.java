import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

class VehicleTypePricing implements PricingStrategy {
    private final Map<VehicleType, Double> hourlyRates;

    public VehicleTypePricing(double bikeRate, double carRate, double truckRate) {
        this.hourlyRates = new EnumMap<>(VehicleType.class);
        hourlyRates.put(VehicleType.BIKE, bikeRate);
        hourlyRates.put(VehicleType.CAR, carRate);
        hourlyRates.put(VehicleType.TRUCK, truckRate);
    }

    @Override
    public double calculateFee(Vehicle vehicle, Duration duration) {
        long minutes = Math.max(1, duration.toMinutes());
        double hours = Math.ceil(minutes / 60.0);
        double rate = hourlyRates.getOrDefault(vehicle.getType(), hourlyRates.get(VehicleType.CAR));
        return hours * rate;
    }
}
