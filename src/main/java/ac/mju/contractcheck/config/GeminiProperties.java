package ac.mju.contractcheck.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Gemini API 접속 설정(contractcheck.llm.gemini.*). 키는 환경변수(GEMINI_API_KEY)로만 받는다.
 * {@code contractcheck.llm.provider=gemini}일 때 사용한다. 호출 제한 시간·재시도·최대 토큰은 공통 {@link LlmProperties}를 따른다.
 *
 * @param baseUrl Gemini API 기본 주소
 * @param apiKey Gemini API 키. 로그에 남기지 않는다.
 * @param model Gemini 모델 ID
 */
@ConfigurationProperties(prefix = "contractcheck.llm.gemini")
public record GeminiProperties(
        @DefaultValue("https://generativelanguage.googleapis.com") String baseUrl,
        @DefaultValue("unset") String apiKey,
        @DefaultValue("gemini-3.5-flash-lite") String model) {

    /** 잘못된 값이면 호출할 때가 아니라 시작할 때 실패한다. */
    public GeminiProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("contractcheck.llm.gemini.base-url은 비어 있을 수 없습니다.");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("contractcheck.llm.gemini.model은 비어 있을 수 없습니다.");
        }
    }
}
