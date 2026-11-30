package ac.mju.contractcheck.service;

import ac.mju.contractcheck.client.PaymentGatewayClient;
import ac.mju.contractcheck.config.TossDepositProperties;
import ac.mju.contractcheck.config.TossProperties;
import ac.mju.contractcheck.domain.GatewayPayment;
import ac.mju.contractcheck.domain.Payment;
import ac.mju.contractcheck.domain.VirtualAccount;
import ac.mju.contractcheck.domain.enums.GatewayAction;
import ac.mju.contractcheck.domain.enums.GatewayOutcome;
import ac.mju.contractcheck.domain.enums.PaymentStatus;
import ac.mju.contractcheck.global.error.ApiException;
import ac.mju.contractcheck.repository.PaymentRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * FR-PAY-03 무통장입금(가상계좌) 입금 확인.
 *
 * <p>웹훅 본문의 상태는 믿지 않는다. 비밀값이 저장한 값과 같은지 확인한 뒤 토스에 주문을 다시 조회해, 조회 결과가 DONE이고 주문 번호·금액이
 * 같을 때만 지급한다. 웹훅이 오지 않아도(로컬, 등록 전) 결제 내역 조회와 주기 작업이 같은 방법으로 확인한다.
 * 토스 호출은 트랜잭션 밖이고, 지급은 대기 상태에서 한 번만 일어난다.
 */
@Slf4j
@Service
public class DepositService {

    private static final int MAX_ATTEMPTS = 5;
    private static final int SUCCESS_HTTP_STATUS = 200;
    /** 더는 입금될 수 없는 토스 상태. */
    private static final Set<String> CLOSED = Set.of("CANCELED", "EXPIRED", "ABORTED");

    private final PaymentRepository payments;
    private final CreditService credits;
    private final TransactionTemplate transaction;
    private final ObjectProvider<PaymentGatewayClient> gateways;
    private final TossProperties toss;
    private final TossDepositProperties deposit;

    public DepositService(
            @NonNull PaymentRepository payments,
            @NonNull CreditService credits,
            @NonNull TransactionTemplate transaction,
            @NonNull ObjectProvider<PaymentGatewayClient> gateways,
            @NonNull TossProperties toss,
            @NonNull TossDepositProperties deposit) {
        this.payments = payments;
        this.credits = credits;
        this.transaction = transaction;
        this.gateways = gateways;
        this.toss = toss;
        this.deposit = deposit;
        if (deposit.autoCompleteAllowed(toss)) {
            log.warn("무통장입금 테스트 자동 입금이 켜져 있습니다. 실제 입금 없이 이용권이 지급됩니다. delay={}", deposit.testAutoCompleteDelay());
        } else if (deposit.testAutoComplete()) {
            log.warn("시크릿 키가 테스트 키가 아니어서 무통장입금 테스트 자동 입금 설정을 무시합니다.");
        }
    }

    /** 결제의 입금 계좌. 가상계좌 결제가 아니면 비어 있다. */
    public Optional<VirtualAccount> account(@NonNull Payment payment) {
        if (payment.status() == PaymentStatus.READY || payment.status() == PaymentStatus.IN_PROGRESS) {
            return Optional.empty();
        }
        return payments.findRaw(payment.id()).flatMap(raw -> VirtualAccountResponse.parse(raw).account());
    }

    /**
     * FR-PAY-03 토스 {@code DEPOSIT_CALLBACK} 웹훅. 없는 주문은 재전송이 쌓이지 않도록 조용히 끝낸다.
     * 비밀값이 다르면 403 FORBIDDEN이다. 조회에 실패하면 예외를 그대로 던져 토스가 다시 보내게 한다.
     */
    public void depositCallback(String orderId, String secret) {
        Optional<Payment> found = payments.findByOrderId(orderId);
        if (found.isEmpty()) {
            log.warn("입금 웹훅의 주문이 없습니다 orderId={}", orderId);
            return;
        }
        Payment payment = found.get();
        String expected = payments.findRaw(payment.id()).map(raw -> VirtualAccountResponse.parse(raw).secret()).orElse("");
        if (expected.isEmpty() || secret == null
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8))) {
            log.warn("입금 웹훅 비밀값이 다릅니다 orderId={}", orderId);
            throw new ApiException(403, "FORBIDDEN", "웹훅을 확인할 수 없습니다.");
        }
        sync(payment);
    }

    /**
     * 입금 대기 중인 결제를 토스에 조회해 반영한다. 대기 상태가 아니면 지급하지 않는다.
     * 지급한 뒤 입금이 취소된 경우는 상태를 바꾸지 않고 수동 확인이 필요하다고 남긴다.
     * TODO(FR-PAY-04): 입금 취소·환불 때의 이용권 회수(사용분이 있을 때의 처리는 스펙 미정).
     */
    public void sync(@NonNull Payment payment) {
        PaymentGatewayClient gateway = gateways.getIfAvailable();
        if (gateway == null || (payment.status() != PaymentStatus.WAITING_FOR_DEPOSIT && payment.status() != PaymentStatus.DONE)) {
            return;
        }
        GatewayPayment found = gateway.find(payment.orderId());
        if (found.totalAmount() != payment.amount() || !payment.orderId().equals(found.orderId())) {
            log.error("토스 조회 결과가 주문과 다릅니다 orderId={} expectedAmount={} actualAmount={}",
                    payment.orderId(), payment.amount(), found.totalAmount());
            return;
        }
        if (payment.status() == PaymentStatus.DONE) {
            if (!"DONE".equals(found.status()) && account(payment).isPresent()) {
                log.error("지급이 끝난 무통장입금의 상태가 바뀌었습니다. 수동 확인이 필요합니다 orderId={} status={}",
                        payment.orderId(), found.status());
            }
            return;
        }
        if ("DONE".equals(found.status())) {
            complete(payment, found.approvedAt(), found.raw());
        } else if (CLOSED.contains(found.status())) {
            close(payment, found.raw());
        } else if ("WAITING_FOR_DEPOSIT".equals(found.status()) && autoCompleteDue(payment)) {
            log.warn("테스트 자동 입금 처리 orderId={}", payment.orderId());
            complete(payment, Instant.now(), found.raw());
        }
    }

    /** 입금을 기다리는 결제를 모두 확인한다. 한 건이 실패해도 나머지를 계속한다. */
    public void syncWaiting() {
        payments.findByStatus(PaymentStatus.WAITING_FOR_DEPOSIT).forEach(this::syncQuietly);
    }

    /** 확인에 실패해도 예외를 밖으로 내보내지 않는다. 다음 확인에서 다시 시도한다. */
    public void syncQuietly(@NonNull Payment payment) {
        try {
            sync(payment);
        } catch (RuntimeException exception) {
            log.warn("입금 확인 실패 orderId={} type={}", payment.orderId(), exception.getClass().getSimpleName());
        }
    }

    private boolean autoCompleteDue(Payment payment) {
        if (!deposit.autoCompleteAllowed(toss)) {
            return false;
        }
        Duration delay = deposit.testAutoCompleteDelay();
        return payments.findRaw(payment.id())
                .flatMap(raw -> VirtualAccountResponse.parse(raw).requestedAt())
                .map(requestedAt -> !Instant.now().isBefore(requestedAt.plus(delay)))
                .orElse(true);
    }

    /** 대기 중일 때만 DONE으로 바꾸고 이용권을 지급한다. 지갑 낙관적 락 충돌은 트랜잭션을 통째로 다시 시도한다. */
    private void complete(Payment payment, Instant approvedAt, String response) {
        Payment done = payment.confirmed(payment.paymentKey(), payment.method(), approvedAt == null ? Instant.now() : approvedAt);
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                transaction.executeWithoutResult(status -> {
                    if (!payments.transition(payment.id(), PaymentStatus.WAITING_FOR_DEPOSIT, PaymentStatus.DONE)) {
                        return;
                    }
                    payments.save(done);
                    credits.grantPaidOnce(payment.owner(), payment.id(), payment.creditsAdded());
                    payments.appendGatewayLog(payment.id(), GatewayAction.LOOKUP, GatewayOutcome.SUCCESS, SUCCESS_HTTP_STATUS, response);
                    log.info("입금 확인 orderId={} owner={} amount={}", payment.orderId(), payment.owner(), payment.amount());
                });
                return;
            } catch (ObjectOptimisticLockingFailureException exception) {
                log.debug("입금 지급 충돌 재시도 orderId={} attempt={}", payment.orderId(), attempt);
            }
        }
        throw new IllegalStateException("입금 지급 동시성 충돌이 계속된다");
    }

    private void close(Payment payment, String response) {
        transaction.executeWithoutResult(status -> {
            if (payments.transition(payment.id(), PaymentStatus.WAITING_FOR_DEPOSIT, PaymentStatus.CANCELED)) {
                payments.appendGatewayLog(payment.id(), GatewayAction.LOOKUP, GatewayOutcome.SUCCESS, SUCCESS_HTTP_STATUS, response);
                log.info("입금 대기 종료 orderId={}", payment.orderId());
            }
        });
    }
}
