package ac.mju.contractcheck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TossDepositPropertiesTest {

    private static TossProperties toss(String secretKey) {
        return new TossProperties("https://api.tosspayments.com", secretKey, Duration.ofSeconds(15));
    }

    @Test
    @DisplayName("FR-PAY-03 테스트 자동 입금은 설정을 켜고 테스트 키일 때만 허용한다")
    void allowsOnlyTestKeys() {
        TossDepositProperties on = new TossDepositProperties(true, Duration.ZERO);
        TossDepositProperties off = new TossDepositProperties(false, Duration.ZERO);

        assertThat(on.autoCompleteAllowed(toss("test_sk_abc"))).isTrue();
        assertThat(on.autoCompleteAllowed(toss("live_sk_abc"))).isFalse();
        assertThat(on.autoCompleteAllowed(toss(""))).isFalse();
        assertThat(off.autoCompleteAllowed(toss("test_sk_abc"))).isFalse();
    }
}
