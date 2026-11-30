package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ac.mju.contractcheck.client.PaymentGatewayClient;
import ac.mju.contractcheck.client.PaymentGatewayException;
import ac.mju.contractcheck.domain.GatewayPayment;
import ac.mju.contractcheck.domain.OAuthProfile;
import ac.mju.contractcheck.domain.Payment;
import ac.mju.contractcheck.domain.Product;
import ac.mju.contractcheck.domain.UserId;
import ac.mju.contractcheck.domain.VirtualAccount;
import ac.mju.contractcheck.domain.enums.PaymentStatus;
import ac.mju.contractcheck.global.error.ApiException;
import ac.mju.contractcheck.global.error.ConflictException;
import ac.mju.contractcheck.repository.PaymentRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** FR-PAY-02·03 무통장입금: 계좌 발급은 지급하지 않고, 확인된 입금만 한 번 지급한다. 토스 호출만 가짜다. */
@SpringBootTest
@ActiveProfiles("test")
class DepositServiceTest {

    @Autowired PaymentService payments;
    @Autowired DepositService deposits;
    @Autowired PaymentRepository paymentRepository;
    @Autowired CreditService credits;
    @Autowired AuthService auth;
    @MockitoBean PaymentGatewayClient gateway;

    private final String paymentKey = "pay_key_" + UUID.randomUUID();
    private final String secret = "ps_" + UUID.randomUUID();
    private UserId owner;
    private Payment order;

    @BeforeEach
    void issueVirtualAccount() {
        String providerUserId = UUID.randomUUID().toString();
        owner = auth.signIn(new OAuthProfile("kakao", providerUserId, providerUserId + "@example.com", "닉네임")).id();
        order = payments.order(owner, paymentRepository.saveProduct(new Product(0, "분석 5회", 5, 4900, true)).id());
        when(gateway.confirm(paymentKey, order.orderId(), 4900)).thenReturn(gatewayPayment("WAITING_FOR_DEPOSIT", 4900));
        payments.confirm(owner, paymentKey, order.orderId(), 4900);
    }

    private GatewayPayment gatewayPayment(String status, int amount) {
        String raw = """
                {"status":"%s","secret":"%s","requestedAt":"%s",
                 "virtualAccount":{"bankCode":"88","accountNumber":"X6505636518308","dueDate":"2099-01-01T00:00:00+09:00"}}
                """.formatted(status, secret, OffsetDateTime.now());
        return new GatewayPayment(paymentKey, order.orderId(), status, "가상계좌", amount,
                "DONE".equals(status) ? Instant.parse("2026-11-30T01:00:00Z") : null, raw);
    }

    private Payment stored() {
        return paymentRepository.findOwned(order.id(), owner).orElseThrow();
    }

    @Test
    @DisplayName("FR-PAY-02 가상계좌를 발급하면 입금 대기로 저장하고 계좌를 알려 주며 이용권은 지급하지 않는다")
    void waitsForDepositWithoutGranting() {
        assertThat(stored().status()).isEqualTo(PaymentStatus.WAITING_FOR_DEPOSIT);
        assertThat(deposits.account(stored())).contains(
                new VirtualAccount("88", "X6505636518308", "2099-01-01T00:00:00+09:00"));
        assertThat(credits.me(owner).paidRemaining()).isZero();
    }

    @Test
    @DisplayName("FR-PAY-03 비밀값이 맞고 조회 결과가 DONE이면 한 번만 지급한다(웹훅 재전송)")
    void grantsOnceAfterVerifiedCallback() {
        when(gateway.find(order.orderId())).thenReturn(gatewayPayment("DONE", 4900));

        deposits.depositCallback(order.orderId(), secret);
        deposits.depositCallback(order.orderId(), secret);

        assertThat(stored().status()).isEqualTo(PaymentStatus.DONE);
        assertThat(stored().approvedAt()).isEqualTo(Instant.parse("2026-11-30T01:00:00Z"));
        assertThat(credits.me(owner).paidRemaining()).isEqualTo(5);
    }

    @Test
    @DisplayName("FR-PAY-03 비밀값이 다르면 403이고 토스를 조회하지 않는다")
    void rejectsWrongSecret() {
        assertThatThrownBy(() -> deposits.depositCallback(order.orderId(), "wrong"))
                .isInstanceOfSatisfying(ApiException.class, exception -> assertThat(exception.status()).isEqualTo(403));

        verify(gateway, never()).find(order.orderId());
        assertThat(stored().status()).isEqualTo(PaymentStatus.WAITING_FOR_DEPOSIT);
        assertThat(credits.me(owner).paidRemaining()).isZero();
    }

    @Test
    @DisplayName("FR-PAY-03 조회 결과가 아직 입금 대기이거나 금액이 다르면 지급하지 않는다")
    void doesNotGrantUnlessLookupConfirms() {
        when(gateway.find(order.orderId()))
                .thenReturn(gatewayPayment("WAITING_FOR_DEPOSIT", 4900))
                .thenReturn(gatewayPayment("DONE", 100));

        deposits.depositCallback(order.orderId(), secret);
        deposits.depositCallback(order.orderId(), secret);

        assertThat(stored().status()).isEqualTo(PaymentStatus.WAITING_FOR_DEPOSIT);
        assertThat(credits.me(owner).paidRemaining()).isZero();
    }

    @Test
    @DisplayName("FR-PAY-03 결제 내역을 열면 입금을 확인하고, 조회에 실패해도 내역은 돌려준다")
    void listSyncsWaitingPayments() {
        when(gateway.find(order.orderId()))
                .thenThrow(new PaymentGatewayException("장애"))
                .thenReturn(gatewayPayment("DONE", 4900));

        assertThat(payments.list(owner)).extracting(Payment::status).containsExactly(PaymentStatus.WAITING_FOR_DEPOSIT);
        assertThat(payments.list(owner)).extracting(Payment::status).containsExactly(PaymentStatus.DONE);
        assertThat(credits.me(owner).paidRemaining()).isEqualTo(5);
    }

    @Test
    @DisplayName("FR-PAY-03 입금 기한이 지나 만료되면 취소로 닫는다")
    void closesExpiredAccount() {
        when(gateway.find(order.orderId())).thenReturn(gatewayPayment("EXPIRED", 4900));

        deposits.syncWaiting();

        assertThat(stored().status()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(credits.me(owner).paidRemaining()).isZero();
    }

    @Test
    @DisplayName("FR-PAY-04 무통장입금 결제는 취소 요청을 409로 거절한다")
    void rejectsCancel() {
        assertThatThrownBy(() -> payments.cancel(owner, order.id()))
                .isInstanceOfSatisfying(ConflictException.class,
                        exception -> assertThat(exception.code()).isEqualTo("CANCEL_NOT_SUPPORTED"));
        assertThat(stored().status()).isEqualTo(PaymentStatus.WAITING_FOR_DEPOSIT);
    }
}
