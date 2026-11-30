package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ac.mju.contractcheck.client.PaymentGatewayClient;
import ac.mju.contractcheck.domain.GatewayPayment;
import ac.mju.contractcheck.domain.OAuthProfile;
import ac.mju.contractcheck.domain.Payment;
import ac.mju.contractcheck.domain.Product;
import ac.mju.contractcheck.domain.UserId;
import ac.mju.contractcheck.domain.enums.PaymentStatus;
import ac.mju.contractcheck.repository.PaymentRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 테스트 키에서 자동 입금을 켜면, 정한 시간이 지난 입금 대기 결제를 입금된 것으로 처리한다. */
@SpringBootTest(properties = {
        "contractcheck.toss.secret-key=test_sk_unit",
        "contractcheck.toss.deposit.test-auto-complete=true",
        "contractcheck.toss.deposit.test-auto-complete-delay=1h"})
@ActiveProfiles("test")
class DepositAutoCompleteTest {

    @Autowired PaymentService payments;
    @Autowired DepositService deposits;
    @Autowired PaymentRepository paymentRepository;
    @Autowired CreditService credits;
    @Autowired AuthService auth;
    @MockitoBean PaymentGatewayClient gateway;

    @Test
    @DisplayName("FR-PAY-03 지연 시간 전에는 기다리고, 지난 뒤에는 한 번 지급한다")
    void completesAfterDelay() {
        assertThat(syncAfterIssuing(OffsetDateTime.now())).isEqualTo(PaymentStatus.WAITING_FOR_DEPOSIT);
        assertThat(syncAfterIssuing(OffsetDateTime.now().minusHours(2))).isEqualTo(PaymentStatus.DONE);
    }

    private PaymentStatus syncAfterIssuing(OffsetDateTime requestedAt) {
        String providerUserId = UUID.randomUUID().toString();
        UserId owner = auth.signIn(new OAuthProfile("kakao", providerUserId, providerUserId + "@example.com", "닉네임")).id();
        Payment order = payments.order(owner, paymentRepository.saveProduct(new Product(0, "분석 5회", 5, 4900, true)).id());
        String paymentKey = "pay_key_" + UUID.randomUUID();
        String raw = """
                {"secret":"s","requestedAt":"%s","virtualAccount":{"bankCode":"88","accountNumber":"1","dueDate":""}}
                """.formatted(requestedAt);
        GatewayPayment waiting = new GatewayPayment(paymentKey, order.orderId(), "WAITING_FOR_DEPOSIT", "가상계좌", 4900, null, raw);
        when(gateway.confirm(paymentKey, order.orderId(), 4900)).thenReturn(waiting);
        when(gateway.find(order.orderId())).thenReturn(waiting);
        payments.confirm(owner, paymentKey, order.orderId(), 4900);

        deposits.sync(paymentRepository.findOwned(order.id(), owner).orElseThrow());
        deposits.sync(paymentRepository.findOwned(order.id(), owner).orElseThrow());

        PaymentStatus status = paymentRepository.findOwned(order.id(), owner).orElseThrow().status();
        assertThat(credits.me(owner).paidRemaining()).isEqualTo(status == PaymentStatus.DONE ? 5 : 0);
        return status;
    }
}
