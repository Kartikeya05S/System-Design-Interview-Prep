import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class StackOverflowDemo {
    public static void main(String[] args) {
        StackOverflowService service = new StackOverflowService();

        User alice = service.createUser("Alice");
        User bob = service.createUser("Bob");
        User charlie = service.createUser("Charlie");

        Set<Tag> tags = new HashSet<>(Arrays.asList(
                new Tag("java"),
                new Tag("collections")
        ));

        Question question = service.postQuestion(
                alice,
                "How to remove duplicates from a list?",
                "What is an efficient way to remove duplicates in Java?",
                tags
        );

        Answer answer1 = service.postAnswer(bob, question, "Use a HashSet and then convert back.");
        Answer answer2 = service.postAnswer(charlie, question, "Use streams with distinct().");

        service.vote(alice, answer1, VoteType.UPVOTE);
        service.vote(alice, answer2, VoteType.UPVOTE);
        service.vote(bob, question, VoteType.UPVOTE);

        service.acceptAnswer(alice, question, answer2);

        List<Question> results = service.searchQuestions(Arrays.asList(
                new KeywordSearchStrategy("duplicates"),
                new TagSearchStrategy("java")
        ));

        System.out.println("Search results: " + results.size());
        for (Question q : results) {
            System.out.println("- " + q.getTitle());
        }

        System.out.println("Alice reputation: " + alice.getReputation());
        System.out.println("Bob reputation: " + bob.getReputation());
        System.out.println("Charlie reputation: " + charlie.getReputation());
    }
}
