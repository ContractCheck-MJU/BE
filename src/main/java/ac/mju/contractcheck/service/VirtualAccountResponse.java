package ac.mju.contractcheck.service;

import ac.mju.contractcheck.domain.VirtualAccount;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가상계좌 결제의 토스 승인 응답 원문(payments.raw)에서 필요한 값을 읽는다. 원문에는 웹훅 검증용 비밀값(secret)이 있어
 * 로그와 API 응답에 싣지 않는다. 읽을 수 없는 원문이면 모든 값이 비어 있다.
 *
 * @param account 입금할 계좌. 가상계좌 결제가 아니면 비어 있다.
 * @param secret 웹훅이 보낸 값과 비교할 비밀값. 없으면 빈 문자열이다.
 * @param requestedAt 결제를 요청한 시각. 없으면 비어 있다.
 */
record VirtualAccountResponse(Optional<VirtualAccount> account, String secret, Optional<Instant> requestedAt) {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final VirtualAccountResponse NONE = new VirtualAccountResponse(Optional.empty(), "", Optional.empty());

    static VirtualAccountResponse parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        try {
            JsonNode root = JSON.readTree(raw);
            // H2는 JSON 문자열을 한 번 더 감싸 돌려준다.
            if (root.isString()) {
                root = JSON.readTree(root.asString());
            }
            JsonNode account = root.path("virtualAccount");
            String number = account.path("accountNumber").asString("");
            Optional<VirtualAccount> found = number.isEmpty()
                    ? Optional.empty()
                    : Optional.of(new VirtualAccount(
                            account.path("bankCode").asString(""), number, account.path("dueDate").asString("")));
            return new VirtualAccountResponse(found, root.path("secret").asString(""), time(root.path("requestedAt").asString("")));
        } catch (JacksonException exception) {
            return NONE;
        }
    }

    private static Optional<Instant> time(String value) {
        if (value.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(OffsetDateTime.parse(value).toInstant());
        } catch (DateTimeParseException exception) {
            return Optional.empty();
        }
    }
}
