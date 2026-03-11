public class ReputationManager implements PostObserver {
    private static final int UPVOTE_QUESTION_POINTS = 5;
    private static final int DOWNVOTE_QUESTION_POINTS = -2;
    private static final int UPVOTE_ANSWER_POINTS = 10;
    private static final int DOWNVOTE_ANSWER_POINTS = -2;
    private static final int ACCEPT_ANSWER_POINTS = 15;

    @Override
    public void onPostEvent(Event event) {
        if (event == null || event.getPost() == null || event.getPost().getAuthor() == null) {
            return;
        }

        User author = event.getPost().getAuthor();
        int delta = 0;
        switch (event.getType()) {
            case UPVOTE_QUESTION:
                delta = UPVOTE_QUESTION_POINTS;
                break;
            case DOWNVOTE_QUESTION:
                delta = DOWNVOTE_QUESTION_POINTS;
                break;
            case UPVOTE_ANSWER:
                delta = UPVOTE_ANSWER_POINTS;
                break;
            case DOWNVOTE_ANSWER:
                delta = DOWNVOTE_ANSWER_POINTS;
                break;
            case ACCEPT_ANSWER:
                delta = ACCEPT_ANSWER_POINTS;
                break;
            default:
                return;
        }

        author.updateReputation(delta);
    }
}
