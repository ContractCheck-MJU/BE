package ac.mju.contractcheck.client;

import ac.mju.contractcheck.config.GeminiProperties;
import ac.mju.contractcheck.config.LlmProperties;
import ac.mju.contractcheck.domain.ExplanationContext;
import ac.mju.contractcheck.domain.ExplanationDraft;
import ac.mju.contractcheck.domain.EvidenceHit;
import ac.mju.contractcheck.domain.EvidenceSearch;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gemini REST API({@code POST /v1beta/models/{model}:generateContent})로 조항 설명·수정 문구를 만드는 {@link LlmClient}.
 * {@code contractcheck.llm.provider=gemini}일 때 등록되며, 구조화 출력({@code responseJsonSchema})으로 응답 형식을 고정한다.
 *
 * <p>로그에는 모델·소요 시간·종료 사유만 남기고 조항·근거·응답 본문·API 키는 남기지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "contractcheck.llm", name = "provider", havingValue = "gemini")
public class GeminiLlmClient implements LlmClient {

    private static final String API_KEY_HEADER = "x-goog-api-key";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 응답 JSON 스키마. 두 필드 모두 필수이고 다른 필드는 받지 않는다. */
    static final Map<String, Object> RESPONSE_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "text", Map.of("type", "string", "description", "조항의 쉬운말 설명(3~5문장)"),
                    "suggestion", Map.of("type", "string",
                            "description", "임차인이 요청할 수정 문구 제안. 고칠 필요가 없으면 그 이유")),
            "required", List.of("text", "suggestion"),
            "additionalProperties", false);

    private final RestClient restClient;
    private final LlmProperties llm;
    private final GeminiProperties gemini;

    public GeminiLlmClient(
            @NonNull @Qualifier("geminiRestClient") RestClient restClient,
            @NonNull LlmProperties llm,
            @NonNull GeminiProperties gemini) {
        this.restClient = restClient;
        this.llm = llm;
        this.gemini = gemini;
    }

    static final String SEARCH_TOOL = "search_law";
    static final int MAX_SEARCH_ROUNDS = 3;
    private static final Set<String> DOC_TYPES = Set.of("LAW", "PRECEDENT");

    /** 모델에 알려 주는 검색 도구. */
    private static final Map<String, Object> SEARCH_DECLARATION = Map.of(
            "name", SEARCH_TOOL,
            "description", "한국의 주택 임대차 관련 법령 조문과 판례를 검색한다.",
            "parametersJsonSchema", Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "query", Map.of("type", "string", "description", "찾을 법적 쟁점을 담은 한국어 문장"),
                            "doc_type", Map.of("type", "string", "enum", List.of("LAW", "PRECEDENT"),
                                    "description", "법령만 또는 판례만 찾을 때 지정한다. 생략하면 둘 다 찾는다.")),
                    "required", List.of("query")));

    /** Gemini가 채우는 응답 JSON({@link #RESPONSE_SCHEMA}). */
    record ExplanationOutput(String text, String suggestion) {}

    private record Response(int status, byte[] body) {}

    @Override
    public ExplanationDraft explain(@NonNull ExplanationContext context) {
        requireApiKey();
        Map<String, Object> payload = requestBody(context);
        long startedAt = System.nanoTime();
        Response response = sendWithRetries(payload);
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
        return parse(response.body(), elapsedMillis, ExplanationPrompts.PROMPT_VERSION);
    }

    /**
     * function calling으로 검색하며 설명을 만든다. 첫 요청은 검색을 강제하고(Gemini는 강제 호출과 JSON 스키마를 함께 받지 않아
     * 이때만 스키마를 뺀다), 그 뒤에는 JSON 답을 받는다. 검색은 {@value #MAX_SEARCH_ROUNDS}번까지고 마지막 요청은 도구 호출을 막는다.
     */
    @Override
    public ExplanationDraft explain(@NonNull ExplanationContext context, @NonNull EvidenceSearch search) {
        requireApiKey();
        List<Object> contents = new ArrayList<>();
        contents.add(userContent(context));
        long startedAt = System.nanoTime();
        for (int round = 0; round <= MAX_SEARCH_ROUNDS; round++) {
            boolean first = round == 0;
            String mode = first ? "ANY" : round == MAX_SEARCH_ROUNDS ? "NONE" : "AUTO";
            Response response = sendWithRetries(searchRequestBody(contents, mode, !first));
            JsonNode content = readTree(response.body()).path("candidates").path(0).path("content");
            List<JsonNode> calls = functionCalls(content);
            if (calls.isEmpty()) {
                if (first) {
                    continue; // 스키마 없이 받은 답은 쓰지 않고 JSON 형식으로 다시 요청한다.
                }
                long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
                return parse(response.body(), elapsedMillis, ExplanationPrompts.SEARCH_PROMPT_VERSION);
            }
            // 모델의 응답(thoughtSignature 포함)을 그대로 돌려줘야 다음 요청이 받아들여진다.
            contents.add(content);
            contents.add(Map.of("role", "user", "parts", calls.stream().map(call -> functionResponse(call, search)).toList()));
        }
        throw new LlmException("Gemini가 검색을 반복하고 설명을 만들지 않았습니다.");
    }

    private void requireApiKey() {
        if (gemini.apiKey() == null || gemini.apiKey().isBlank() || "unset".equals(gemini.apiKey())) {
            throw new LlmException("Gemini API 키가 설정되지 않았습니다.");
        }
    }

    private static List<JsonNode> functionCalls(JsonNode content) {
        List<JsonNode> calls = new ArrayList<>();
        for (JsonNode part : content.path("parts")) {
            if (part.has("functionCall")) {
                calls.add(part.get("functionCall"));
            }
        }
        return calls;
    }

    /** 도구 호출 하나를 실행해 결과를 담는다. 잘못된 호출은 실패시키지 않고 모델에 이유를 알려 준다. */
    private Map<String, Object> functionResponse(JsonNode call, EvidenceSearch search) {
        String name = call.path("name").asString("");
        String query = call.path("args").path("query").asString("").strip();
        String docType = call.path("args").path("doc_type").asString("");
        Map<String, Object> result;
        if (!SEARCH_TOOL.equals(name)) {
            result = Map.of("error", "없는 도구입니다.");
        } else if (query.isEmpty()) {
            result = Map.of("error", "query가 비어 있습니다.");
        } else {
            List<EvidenceHit> hits = search.search(query, DOC_TYPES.contains(docType) ? docType : null);
            log.info("법령 검색 도구 호출 docType={} results={}", docType, hits.size());
            result = Map.of("results", hits.stream().map(hit -> Map.of(
                    "type", hit.docType(), "title", hit.title(), "ref", hit.ref(), "text", hit.text())).toList());
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("name", name);
        if (call.hasNonNull("id")) {
            response.put("id", call.get("id").asString());
        }
        response.put("response", result);
        return Map.of("functionResponse", response);
    }

    private Response sendWithRetries(Map<String, Object> payload) {
        int maxAttempts = llm.maxRetries() + 1;
        LlmException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Response response;
            try {
                response = sendOnce(payload);
            } catch (LlmException exception) {
                last = exception;
                if (attempt == maxAttempts) {
                    throw exception;
                }
                log.info("Gemini 설명 생성 재시도 attempt={}/{}", attempt + 1, maxAttempts);
                continue;
            }
            if (response.status() / 100 == 2) {
                return response;
            }
            LlmException error = new LlmException(
                    "Gemini가 요청을 거절했습니다. status=" + response.status() + " code=" + errorStatus(response.body()));
            if (!retryableStatus(response.status()) || attempt == maxAttempts) {
                throw error;
            }
            last = error;
            log.info("Gemini 설명 생성 재시도 attempt={}/{}", attempt + 1, maxAttempts);
        }
        throw last;
    }

    private Response sendOnce(Map<String, Object> payload) {
        try {
            return restClient.post()
                    .uri("/v1beta/models/{model}:generateContent", gemini.model())
                    .header(API_KEY_HEADER, gemini.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .exchange((request, result) -> new Response(result.getStatusCode().value(), result.bodyTo(byte[].class)));
        } catch (ResourceAccessException exception) {
            if (causedByTimeout(exception)) {
                throw new LlmTimeoutException("Gemini 응답 시간이 초과되었습니다.", exception);
            }
            throw new LlmException("Gemini에 연결하지 못했습니다.", exception);
        } catch (RestClientException exception) {
            throw new LlmException("Gemini를 호출하지 못했습니다. type=" + exception.getClass().getSimpleName(), exception);
        }
    }

    private Map<String, Object> requestBody(ExplanationContext context) {
        return Map.of(
                "systemInstruction", systemInstruction(ExplanationPrompts.SYSTEM_PROMPT),
                "contents", List.of(userContent(context)),
                "generationConfig", generationConfig(true));
    }

    private Map<String, Object> searchRequestBody(List<Object> contents, String mode, boolean structured) {
        return Map.of(
                "systemInstruction",
                systemInstruction(ExplanationPrompts.SYSTEM_PROMPT + ExplanationPrompts.SEARCH_INSTRUCTIONS),
                "contents", List.copyOf(contents),
                "tools", List.of(Map.of("functionDeclarations", List.of(SEARCH_DECLARATION))),
                "toolConfig", Map.of("functionCallingConfig", Map.of("mode", mode)),
                "generationConfig", generationConfig(structured));
    }

    private static Map<String, Object> systemInstruction(String text) {
        return Map.of("parts", List.of(Map.of("text", text)));
    }

    private static Map<String, Object> userContent(ExplanationContext context) {
        return Map.of("role", "user", "parts", List.of(Map.of("text", ExplanationPrompts.userPrompt(context))));
    }

    private Map<String, Object> generationConfig(boolean structured) {
        Map<String, Object> config = new LinkedHashMap<>();
        if (structured) {
            config.put("responseMimeType", "application/json");
            config.put("responseJsonSchema", RESPONSE_SCHEMA);
        }
        config.put("maxOutputTokens", llm.maxTokens());
        config.put("thinkingConfig", Map.of("thinkingLevel", thinkingLevel(llm.effort())));
        return config;
    }

    private static String thinkingLevel(String effort) {
        if (effort == null) {
            return "low";
        }
        return switch (effort.toLowerCase()) {
            case "medium" -> "medium";
            case "high", "xhigh", "max" -> "high";
            default -> "low";
        };
    }

    private ExplanationDraft parse(byte[] body, long elapsedMillis, String promptVersion) {
        JsonNode root = readTree(body);
        JsonNode candidate = root.path("candidates").path(0);
        if (candidate.isMissingNode()) {
            throw new LlmException("Gemini 응답에 후보 결과가 없습니다.");
        }
        String finishReason = candidate.path("finishReason").asString("");
        String model = root.path("modelVersion").asString(gemini.model());
        if (model.isBlank()) {
            model = gemini.model();
        }
        log.info("설명 생성 응답 provider=gemini model={} finishReason={} elapsedMs={}", model, finishReason, elapsedMillis);

        if ("MAX_TOKENS".equals(finishReason)) {
            throw new LlmException("Gemini 응답이 최대 토큰에서 잘렸습니다.");
        }
        if (!finishReason.isEmpty() && !"STOP".equals(finishReason)) {
            throw new LlmException("Gemini가 설명 생성을 완료하지 못했습니다. finishReason=" + finishReason);
        }

        String json = extractText(candidate);
        ExplanationOutput output;
        try {
            output = JSON.readValue(json, ExplanationOutput.class);
        } catch (JacksonException exception) {
            throw new LlmException("Gemini 응답이 약속한 JSON 형식이 아닙니다.", exception);
        }
        try {
            return new ExplanationDraft(trim(output.text()), trim(output.suggestion()), model, promptVersion);
        } catch (IllegalArgumentException exception) {
            throw new LlmException("Gemini 응답의 설명이나 수정 문구가 비어 있습니다.", exception);
        }
    }

    private static JsonNode readTree(byte[] body) {
        if (body == null || body.length == 0) {
            throw new LlmException("Gemini 응답 본문이 비어 있습니다.");
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException exception) {
            throw new LlmException("Gemini 응답을 JSON으로 읽지 못했습니다.", exception);
        }
    }

    /** 생각(thought) 파트는 제외하고 실제 응답 텍스트만 합친다. */
    private static String extractText(JsonNode candidate) {
        StringBuilder joined = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (part.path("thought").asBoolean(false)) {
                continue;
            }
            String text = part.path("text").asString("");
            if (!text.isEmpty()) {
                joined.append(text);
            }
        }
        if (joined.isEmpty()) {
            throw new LlmException("Gemini 응답에 설명이 없습니다.");
        }
        return joined.toString();
    }

    private static String errorStatus(byte[] body) {
        if (body == null || body.length == 0) {
            return "";
        }
        try {
            return JSON.readTree(body).path("error").path("status").asString("");
        } catch (JacksonException exception) {
            return "";
        }
    }

    private static boolean retryableStatus(int status) {
        return status == 429 || status >= 500;
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static boolean causedByTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException
                    || cause instanceof HttpTimeoutException
                    || cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }
}
