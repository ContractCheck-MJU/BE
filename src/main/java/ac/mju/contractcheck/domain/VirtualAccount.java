package ac.mju.contractcheck.domain;

/**
 * 무통장입금(가상계좌) 결제에서 구매자가 입금할 계좌. 토스 승인 응답의 virtualAccount에서 읽으며 본인 결제 응답에만 싣는다.
 *
 * @param bankCode 토스 은행 코드(두 자리)
 * @param accountNumber 입금할 가상계좌 번호
 * @param dueDate 입금 기한(토스가 준 문자열 그대로). 없으면 빈 문자열이다.
 */
public record VirtualAccount(String bankCode, String accountNumber, String dueDate) {}
