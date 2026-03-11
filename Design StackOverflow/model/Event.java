import java.time.LocalDateTime;

public class Event {
    private final EventType type;
    private final User user;
    private final Post post;
    private final LocalDateTime occurredAt;

    public Event(EventType type, User user, Post post) {
        this.type = type;
        this.user = user;
        this.post = post;
        this.occurredAt = LocalDateTime.now();
    }

    public EventType getType() { return type; }
    public User getUser() { return user; }
    public Post getPost() { return post; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
}
