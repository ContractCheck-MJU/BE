package ac.mju.contractcheck.dto.payment;

import ac.mju.contractcheck.domain.UserId;

public record PaymentOrder(String orderId, int amount, String orderName, String customerKey) {

    /** 토스 고객키 접두어. 토스는 고객키를 2~50자로만 받아 한 자리 회원 ID("1")를 그대로 쓰면 결제창이 거절한다. */
    private static final String CUSTOMER_KEY_PREFIX = "user_";

    /** 토스 결제창에 넘길 고객키. 회원마다 같은 값이 나오도록 users.id에 접두어를 붙인다. */
    public static String customerKeyOf(UserId owner) {
        return CUSTOMER_KEY_PREFIX + owner.principalName();
    }
}
