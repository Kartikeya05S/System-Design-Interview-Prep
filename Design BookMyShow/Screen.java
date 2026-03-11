import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class Screen {
    private final String screenId;
    private final String name;
    private final List<Seat> seats;

    public Screen(String name) {
        this.screenId = UUID.randomUUID().toString();
        this.name = name;
        this.seats = new ArrayList<>();
    }

    public void addSeat(Seat seat) {
        if (seat != null && !seats.contains(seat)) {
            seats.add(seat);
        }
    }

    public String getScreenId() { return screenId; }
    public String getName() { return name; }
    public List<Seat> getSeats() { return new ArrayList<>(seats); }
}
