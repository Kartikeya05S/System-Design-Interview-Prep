import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
//VALIDATION CLASS
public class PaymentCheck {
    private final PaymentCheckStatus status;
    private final int insertedAmount;
    private final int changeAmount;
    private final Map<Coin, Integer> changePlan;

    private PaymentCheck(PaymentCheckStatus status, int insertedAmount, int changeAmount,
                         Map<Coin, Integer> changePlan) {
        this.status = status;
        this.insertedAmount = insertedAmount;
        this.changeAmount = changeAmount;
        if (changePlan == null) {
            this.changePlan = Collections.emptyMap();
        } else {
            this.changePlan = Collections.unmodifiableMap(new EnumMap<>(changePlan));
        }
    }

    public static PaymentCheck insufficientFunds(int insertedAmount) {
        return new PaymentCheck(PaymentCheckStatus.INSUFFICIENT_FUNDS, insertedAmount, 0, null);
    }

    public static PaymentCheck noChange(int insertedAmount, int changeAmount) {
        return new PaymentCheck(PaymentCheckStatus.NO_CHANGE, insertedAmount, changeAmount, null);
    }

    public static PaymentCheck ok(int insertedAmount, int changeAmount, Map<Coin, Integer> changePlan) {
        return new PaymentCheck(PaymentCheckStatus.OK, insertedAmount, changeAmount, changePlan);
    }

    public PaymentCheckStatus getStatus() {
        return status;
    }

    public int getInsertedAmount() {
        return insertedAmount;
    }

    public int getChangeAmount() {
        return changeAmount;
    }

    public Map<Coin, Integer> getChangePlan() {
        return changePlan;
    }
}
