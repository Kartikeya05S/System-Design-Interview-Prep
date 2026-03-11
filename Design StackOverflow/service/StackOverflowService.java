import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class StackOverflowService {
    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Question> questions = new HashMap<>();
    private final Map<String, Answer> answers = new HashMap<>();
    private final ReputationManager reputationManager = new ReputationManager();

    public User createUser(String name) {
        User user = new User(name);
        users.put(user.getId(), user);
        return user;
    }

    public Question postQuestion(User author, String title, String body, Set<Tag> tags) {
        String id = UUID.randomUUID().toString();
        Question question = new Question(id, title, body, author, tags);
        question.addObserver(reputationManager);
        questions.put(id, question);
        return question;
    }

    public Answer postAnswer(User author, Question question, String body) {
        if (question == null) {
            throw new IllegalArgumentException("Question is required");
        }
        String id = UUID.randomUUID().toString();
        Answer answer = new Answer(id, body, author, question);
        answer.addObserver(reputationManager);
        question.addAnswer(answer);
        answers.put(id, answer);
        return answer;
    }

    public Comment addComment(User author, Post post, String body) {
        if (post == null) {
            throw new IllegalArgumentException("Post is required");
        }
        String id = UUID.randomUUID().toString();
        Comment comment = new Comment(id, body, author);
        post.addComment(comment);
        return comment;
    }

    public void vote(User voter, Post post, VoteType voteType) {
        if (post == null || voter == null || voteType == null) {
            return;
        }
        post.vote(voter, voteType);
    }

    public void acceptAnswer(User acceptor, Question question, Answer answer) {
        if (question == null || answer == null) {
            return;
        }
        question.acceptAnswer(acceptor, answer);
    }

    public List<Question> searchQuestions(List<SearchStrategy> strategies) {
        List<Question> results = new ArrayList<>(questions.values());
        if (strategies == null) {
            return results;
        }
        for (SearchStrategy strategy : strategies) {
            results = strategy.filter(results);
        }
        return results;
    }

    public List<Question> getAllQuestions() {
        return new ArrayList<>(questions.values());
    }
}
