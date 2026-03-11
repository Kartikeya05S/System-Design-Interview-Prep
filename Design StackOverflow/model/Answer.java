public class Answer extends Post {
    private final Question question;
    private boolean accepted;

    public Answer(String id, String body, User author, Question question) {
        super(id, body, author);
        this.question = question;
        this.accepted = false;
    }

    public Question getQuestion() { return question; }
    public boolean isAccepted() { return accepted; }
    public void markAccepted() { this.accepted = true; }
}
