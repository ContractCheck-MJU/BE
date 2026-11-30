package ac.mju.contractcheck.client;

import ac.mju.contractcheck.config.LlmProperties;
import ac.mju.contractcheck.domain.ExplanationContext;
import ac.mju.contractcheck.domain.ExplanationDraft;
import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Anthropic 공식 Java SDK로 Claude를 부르는 {@link LlmClient}. 구조화 출력(JSON 스키마)으로 설명·수정 문구를 받아
 * 형식이 어긋난 응답을 막는다. 모델이 안전 분류로 거절하면 서버 측 대체 모델(fallbacks: default)이 대신 답한다.
 *
 * <p>스키마는 직접 적는다. SDK의 클래스 기반 구조화 출력은 스키마 생성에 victools 4(Jackson 2)를 쓰는데,
 * Spring AI가 victools 5(Jackson 3)를 끌어와 실행 중 NoSuchMethodError가 난다. 응답 JSON은 프로젝트의 Jackson 3로 읽는다.
 *
 * <p>로그에는 모델·소요 시간·멈춘 이유만 남기고 조항·근거·응답 본문은 남기지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "contractcheck.llm", name = "provider", havingValue = "anthropic", matchIfMissing = true)
@RequiredArgsConstructor
public class AnthropicLlmClient implements LlmClient {

    /** 프롬프트를 바꾸면 올린다. explanations.prompt_version에 저장된다. */
    static final String PROMPT_VERSION = ExplanationPrompts.PROMPT_VERSION;

    /** 거절 시 서버 측 대체 모델 기능(베타). */
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    static final String SYSTEM_PROMPT = ExplanationPrompts.SYSTEM_PROMPT;

    /** 응답 형식. 두 필드 모두 필수이고 다른 필드는 받지 않는다. */
    static final BetaJsonOutputFormat OUTPUT_FORMAT = BetaJsonOutputFormat.builder()
            .schema(BetaJsonOutputFormat.Schema.builder()
                    .putAdditionalProperty("type", JsonValue.from("object"))
                    .putAdditionalProperty("properties", JsonValue.from(Map.of(
                            "text", Map.of("type", "string", "description", "조항의 쉬운말 설명(3~5문장)"),
                            "suggestion", Map.of("type", "string",
                                    "description", "임차인이 요청할 수정 문구 제안. 고칠 필요가 없으면 그 이유"))))
                    .putAdditionalProperty("required", JsonValue.from(List.of("text", "suggestion")))
                    .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                    .build())
            .build();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @NonNull
    private final AnthropicClient client;
    @NonNull
    private final LlmProperties properties;

    /** Claude가 채우는 응답 JSON({@link #OUTPUT_FORMAT}). */
    record ExplanationOutput(String text, String suggestion) {}

    @Override
    public ExplanationDraft explain(@NonNull ExplanationContext context) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(properties.model())
                .maxTokens(properties.maxTokens())
                .system(SYSTEM_PROMPT)
                .addUserMessage(userPrompt(context))
                .addBeta(FALLBACK_BETA)
                .outputConfig(BetaOutputConfig.builder()
                        .format(OUTPUT_FORMAT)
                        .effort(BetaOutputConfig.Effort.of(properties.effort()))
                        .build())
                .fallbacksDefault()
                .build();

        long startedAt = System.nanoTime();
        BetaMessage response = send(params);
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
        String model = response.model().asString();
        String stopReason = response.stopReason().map(BetaStopReason::asString).orElse("");
        log.info("설명 생성 응답 model={} stopReason={} elapsedMs={}", model, stopReason, elapsedMillis);
        return toDraft(response, model);
    }

    private BetaMessage send(MessageCreateParams params) {
        try {
            return client.beta().messages().create(params);
        } catch (AnthropicServiceException exception) {
            throw new LlmException("Claude가 요청을 거절했습니다. status=" + exception.statusCode(), exception);
        } catch (AnthropicException exception) {
            if (causedByTimeout(exception)) {
                throw new LlmTimeoutException("Claude 응답 시간이 초과되었습니다.", exception);
            }
            throw new LlmException("Claude를 호출하지 못했습니다. type=" + exception.getClass().getSimpleName(), exception);
        }
    }

    static ExplanationDraft toDraft(BetaMessage response, String model) {
        BetaStopReason stopReason = response.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stopReason)) {
            throw new LlmException("Claude가 설명 생성을 거절했습니다.");
        }
        if (BetaStopReason.MAX_TOKENS.equals(stopReason)) {
            throw new LlmException("Claude 응답이 최대 토큰에서 잘렸습니다.");
        }
        String json = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .findFirst()
                .orElseThrow(() -> new LlmException("Claude 응답에 설명이 없습니다."));
        ExplanationOutput output;
        try {
            output = JSON.readValue(json, ExplanationOutput.class);
        } catch (JacksonException exception) {
            throw new LlmException("Claude 응답이 약속한 JSON 형식이 아닙니다.", exception);
        }
        try {
            return new ExplanationDraft(trim(output.text()), trim(output.suggestion()), model, PROMPT_VERSION);
        } catch (IllegalArgumentException exception) {
            throw new LlmException("Claude 응답의 설명이나 수정 문구가 비어 있습니다.", exception);
        }
    }

    static String userPrompt(ExplanationContext context) {
        return ExplanationPrompts.userPrompt(context);
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static boolean causedByTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }
}
