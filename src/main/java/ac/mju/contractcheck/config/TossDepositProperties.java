package ac.mju.contractcheck.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 무통장입금 입금 확인 설정(contractcheck.toss.deposit.*).
 *
 * @param testAutoComplete 테스트 자동 입금. 토스는 테스트 입금 API가 없어(개발자센터 화면에서만 가능) 시험을 자동으로 끝내려고 둔다.
 *     시크릿 키가 {@code test_}로 시작할 때만 동작하고, 그 밖의 키에서는 켜도 무시한다. 기본은 꺼짐이다.
 * @param testAutoCompleteDelay 계좌를 발급한 뒤 자동 입금으로 처리하기까지 기다리는 시간
 */
@ConfigurationProperties(prefix = "contractcheck.toss.deposit")
public record TossDepositProperties(
        @DefaultValue("false") boolean testAutoComplete,
        @DefaultValue("15s") Duration testAutoCompleteDelay) {

    /** 잘못된 값이면 시작할 때 실패한다. */
    public TossDepositProperties {
        if (testAutoCompleteDelay.isNegative()) {
            throw new IllegalArgumentException("contractcheck.toss.deposit.test-auto-complete-delay는 음수일 수 없습니다.");
        }
    }

    /** 설정을 켰고 시크릿 키가 테스트 키일 때만 true다. */
    public boolean autoCompleteAllowed(TossProperties toss) {
        return testAutoComplete && toss.secretKey().startsWith("test_");
    }
}
