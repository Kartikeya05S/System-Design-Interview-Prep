public class User {
    private String userId;
    private Card card;
    private Account account;

    public User(String userId, Card card, Account account) {
        this.userId = userId;
        this.card = card;
        this.account = account;
    }

    public String getUserId() {
        return userId;
    }

    public Card getCard() {
        return card;
    }

    public Account getAccount() {
        return account;
    }
}
