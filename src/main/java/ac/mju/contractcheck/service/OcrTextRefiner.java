package ac.mju.contractcheck.service;

import ac.mju.contractcheck.client.LlmException;
import ac.mju.contractcheck.client.LlmTimeoutException;
import ac.mju.contractcheck.client.TextTaggingClient;
import ac.mju.contractcheck.domain.TaggedTextEditor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 마스킹이 끝난 OCR 텍스트를 LLM이 단 삭제·띄어쓰기 태그로 정리한다(FR-UPL). LLM이 글자를 지어내지 못하도록 모델은 태그만 달고,
 * 응답은 {@link TaggedTextEditor}가 원문과 대조해 검증한다.
 *
 * <p>정리는 품질을 높이는 부가 단계다. 검증을 통과하고 태그가 달린 응답이 올 때까지 덩어리마다 {@value #MAX_ATTEMPTS}번까지
 * 요청한다. 시간 초과면 더 요청하지 않는다. 클라이언트가 없거나(provider≠gemini) 끝내 실패하면 그 덩어리는 원문 그대로 쓰고
 * 계약서 처리를 실패시키지 않는다. 입력은 호출한 쪽이 먼저 마스킹해야 한다. 긴 텍스트는 줄 단위로 덩어리를 나눠 보내,
 * 한 덩어리가 어긋나도 나머지는 반영된다.
 */
@Slf4j
@Service
public class OcrTextRefiner {

    static final int CHUNK_LIMIT = 500;
    static final int MAX_ATTEMPTS = 10;
    /** 호출 실패(요청 한도·장애)가 이만큼 이어지면 그 덩어리는 더 요청하지 않는다. */
    static final int MAX_CONSECUTIVE_FAILURES = 3;

    private final ObjectProvider<TextTaggingClient> taggingProvider;

    public OcrTextRefiner(@NonNull ObjectProvider<TextTaggingClient> taggingProvider) {
        this.taggingProvider = taggingProvider;
    }

    /** 태그를 반영한 텍스트를 돌려준다. 정리할 수 없으면 입력을 그대로 돌려준다. */
    public String refine(@NonNull String maskedText) {
        TextTaggingClient client = taggingProvider.getIfAvailable();
        if (client == null || maskedText.isBlank()) {
            return maskedText;
        }
        StringBuilder refined = new StringBuilder();
        List<String> chunks = chunks(maskedText);
        int applied = 0;
        for (String chunk : chunks) {
            Optional<String> result = TaggedTextEditor.canTag(chunk) ? tagUntilAccepted(client, chunk) : Optional.empty();
            if (result.isPresent()) {
                applied++;
            }
            refined.append(result.orElse(chunk));
        }
        log.info("OCR 텍스트 정리 chunks={} appliedChunks={}", chunks.size(), applied);
        return refined.toString();
    }

    /** 태그가 달렸고 검증을 통과한 응답이 올 때까지 다시 요청한다. 로그에는 횟수만 남기고 본문은 남기지 않는다. */
    private static Optional<String> tagUntilAccepted(TextTaggingClient client, String chunk) {
        int consecutiveFailures = 0;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && consecutiveFailures < MAX_CONSECUTIVE_FAILURES; attempt++) {
            try {
                String response = client.tag(chunk, attempt);
                consecutiveFailures = 0;
                Optional<String> applied = TaggedTextEditor.apply(chunk, response);
                if (applied.isPresent() && TaggedTextEditor.hasTag(response)) {
                    log.info("OCR 태깅 반영 attempt={}", attempt);
                    return applied;
                }
                log.info("OCR 태깅 거절 attempt={}/{} 태그없음={}", attempt, MAX_ATTEMPTS, applied.isPresent());
            } catch (LlmTimeoutException exception) {
                log.warn("OCR 태깅 시간 초과 attempt={}", attempt);
                break;
            } catch (LlmException exception) {
                consecutiveFailures++;
                log.info("OCR 태깅 호출 실패 attempt={}/{} 원인={}", attempt, MAX_ATTEMPTS, exception.getMessage());
            }
        }
        return Optional.empty();
    }

    /** 줄 경계에서 {@link #CHUNK_LIMIT}자 안팎으로 나눈다. 이어 붙이면 입력과 같다(줄바꿈 포함). */
    static List<String> chunks(String text) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("(?<=\\n)")) {
            if (!current.isEmpty() && current.length() + line.length() > CHUNK_LIMIT) {
                chunks.add(current.toString());
                current.setLength(0);
            }
            current.append(line);
        }
        if (!current.isEmpty()) {
            chunks.add(current.toString());
        }
        return chunks;
    }
}
