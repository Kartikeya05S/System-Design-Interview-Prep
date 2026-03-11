public class Card {
    private String cardNumber;
    private String pin;
    private boolean isActive;

    public Card(String cardNumber, String pin) {
        this.cardNumber = cardNumber;
        this.pin = pin;
        this.isActive = true;
    }

    public String getCardNumber() {
        return cardNumber;
    }

    public boolean validatePIN(String enteredPIN) {
        return this.pin.equals(enteredPIN);
    }

    public boolean isActive() {
        return isActive;
    }

    public void deactivate() {
        this.isActive = false;
    }
}
