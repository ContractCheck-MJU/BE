package ac.mju.contractcheck.dto.payment;

import ac.mju.contractcheck.domain.Payment;
import ac.mju.contractcheck.domain.VirtualAccount;
import ac.mju.contractcheck.domain.enums.PaymentStatus;

/**
 * 결제 승인 응답.
 *
 * @param status DONE 또는 WAITING_FOR_DEPOSIT(무통장입금 입금 대기)
 * @param creditsAdded 이번에 지급한 이용권 횟수. 입금 대기면 0이다.
 * @param virtualAccount 입금할 계좌. 입금 대기가 아니면 null이다.
 */
public record ConfirmedPayment(long paymentId, String status, int creditsAdded, Account virtualAccount) {

    public record Account(String bankCode, String accountNumber, String dueDate) {}

    public static ConfirmedPayment from(Payment payment, VirtualAccount account) {
        boolean waiting = payment.status() == PaymentStatus.WAITING_FOR_DEPOSIT;
        return new ConfirmedPayment(
                payment.id(),
                payment.status().name(),
                waiting ? 0 : payment.creditsAdded(),
                waiting && account != null ? new Account(account.bankCode(), account.accountNumber(), account.dueDate()) : null);
    }
}
