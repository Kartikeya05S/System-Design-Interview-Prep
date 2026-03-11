import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class UserSearchStrategy implements SearchStrategy {
    private final String userName;

    public UserSearchStrategy(String userName) {
        this.userName = userName == null ? "" : userName.toLowerCase(Locale.ROOT);
    }

    @Override
    public List<Question> filter(List<Question> questions) {
        if (userName.isEmpty()) {
            return questions;
        }
        List<Question> result = new ArrayList<>();
        for (Question question : questions) {
            User author = question.getAuthor();
            if (author != null && author.getName().toLowerCase(Locale.ROOT).contains(userName)) {
                result.add(question);
            }
        }
        return result;
    }
}
