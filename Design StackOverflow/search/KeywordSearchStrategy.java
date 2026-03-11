import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class KeywordSearchStrategy implements SearchStrategy {
    private final String keyword;

    public KeywordSearchStrategy(String keyword) {
        this.keyword = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
    }

    @Override
    public List<Question> filter(List<Question> questions) {
        if (keyword.isEmpty()) {
            return questions;
        }
        List<Question> result = new ArrayList<>();
        for (Question question : questions) {
            String title = question.getTitle() == null ? "" : question.getTitle().toLowerCase(Locale.ROOT);
            String body = question.getBody() == null ? "" : question.getBody().toLowerCase(Locale.ROOT);
            if (title.contains(keyword) || body.contains(keyword)) {
                result.add(question);
            }
        }
        return result;
    }
}
