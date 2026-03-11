import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Question extends Post {
    private final String title;
    private final List<Answer> answers = new ArrayList<>();
    private final Set<Tag> tags = new HashSet<>();
    private Answer acceptedAnswer;

    public Question(String id, String title, String body, User author) {
        super(id, body, author);
        this.title = title;
    }

    public Question(String id, String title, String body, User author, Set<Tag> tags) {
        this(id, title, body, author);
        if (tags != null) {
            this.tags.addAll(tags);
        }
    }

    public void addAnswer(Answer answer) {
        if (answer != null) {
            answers.add(answer);
        }
    }

    public void addTag(Tag tag) {
        if (tag != null) {
            tags.add(tag);
        }
    }

    public void addTags(Set<Tag> tags) {
        if (tags != null) {
            this.tags.addAll(tags);
        }
    }

    public void acceptAnswer(User user, Answer answer) {
        if (answer == null || !answers.contains(answer)) {
            return;
        }
        this.acceptedAnswer = answer;
        answer.markAccepted();
        answer.notifyObservers(new Event(EventType.ACCEPT_ANSWER, user, answer));
    }

    public String getTitle() { return title; }
    public List<Answer> getAnswers() { return new ArrayList<>(answers); }
    public Set<Tag> getTags() { return new HashSet<>(tags); }
    public Answer getAcceptedAnswer() { return acceptedAnswer; }
}
