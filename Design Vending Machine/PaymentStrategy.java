public interface PaymentStrategy {
    void begin();
    void acceptCoin(Coin coin);
    int getInsertedAmount();
    PaymentCheck check(int price);
    void commit(PaymentCheck check);
    void refund();
}
