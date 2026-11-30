package ac.mju.contractcheck.domain.enums;

/** 결제 대행사(토스)에 보낸 요청 종류. 이름이 DB(payment_gateway_logs.action)에 저장되므로 바꾸지 않는다. */
public enum GatewayAction {
    /** 결제 승인(POST /v1/payments/confirm). 취소는 FR-PAY-04에서 추가한다. */
    CONFIRM,
    /** 입금 확인을 위한 결제 조회(GET /v1/payments/orders/{orderId}). */
    LOOKUP
}
