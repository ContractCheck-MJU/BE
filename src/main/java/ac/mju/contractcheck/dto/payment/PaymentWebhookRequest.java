package ac.mju.contractcheck.dto.payment;

/**
 * 토스 웹훅 본문. 이벤트마다 형식이 다르다.
 *
 * @param eventType 결제 상태 변경 이벤트의 유형. 가상계좌 입금(DEPOSIT_CALLBACK)에는 없다.
 * @param data 결제 상태 변경 이벤트의 본문
 * @param orderId 가상계좌 입금 이벤트의 주문 번호
 * @param secret 가상계좌 입금 이벤트의 검증값. 승인 응답의 secret과 같아야 한다. 로그에 남기지 않는다.
 * @param status 가상계좌 입금 이벤트의 상태. 믿지 않고 토스에 다시 조회한다.
 */
public record PaymentWebhookRequest(String eventType, PaymentWebhookData data, String orderId, String secret, String status) {}
