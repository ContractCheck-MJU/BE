package ac.mju.contractcheck.dto.payment;

import ac.mju.contractcheck.domain.Payment;
import ac.mju.contractcheck.domain.VirtualAccount;
import ac.mju.contractcheck.domain.enums.PaymentStatus;
import java.time.Instant;

/**
 * 결제 내역 한 건.
 *
 * @param method 결제 수단(토스 응답). 승인 전에는 빈 문자열이다.
 * @param approvedAt 승인(입금 확인) 시각. 없으면 null이다.
 * @param virtualAccount 입금할 계좌. 입금 대기가 아니면 null이다.
 */
public record PaymentItem(
        long paymentId,
        String orderId,
        int amount,
        String status,
        String orderName,
        String method,
        Instant approvedAt,
        Account virtualAccount) {

    public record Account(String bankCode, String accountNumber, String dueDate) {}

    public static PaymentItem from(Payment payment, VirtualAccount account) {
        boolean waiting = payment.status() == PaymentStatus.WAITING_FOR_DEPOSIT;
        return new PaymentItem(payment.id(), payment.orderId(), payment.amount(), payment.status().name(),
                payment.orderName(), payment.method(), payment.approvedAt(),
                waiting && account != null ? new Account(account.bankCode(), account.accountNumber(), account.dueDate()) : null);
    }
}
