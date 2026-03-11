import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TagSearchStrategy implements SearchStrategy {
    private final String tagName;

    public TagSearchStrategy(String tagName) {
        this.tagName = tagName == null ? "" : tagName.toLowerCase(Locale.ROOT);
    }

    @Override
    public List<Question> filter(List<Question> questions) {
        if (tagName.isEmpty()) {
            return questions;
        }
        List<Question> result = new ArrayList<>();
        for (Question question : questions) {
            for (Tag tag : question.getTags()) {
                if (tag.getName().toLowerCase(Locale.ROOT).contains(tagName)) {
                    result.add(question);
                    break;
                }
            }
        }
        return result;
    }
}
