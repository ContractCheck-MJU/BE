package ac.mju.contractcheck.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ac.mju.contractcheck.config.GeminiProperties;
import ac.mju.contractcheck.config.LlmProperties;
import ac.mju.contractcheck.domain.EvidenceHit;
import ac.mju.contractcheck.domain.ExplanationContext;
import ac.mju.contractcheck.domain.ExplanationDraft;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Gemini generateContent 호출 계약과 응답·오류 변환. 실제 API는 부르지 않고 MockRestServiceServer로 흉내 낸다. */
class GeminiLlmClientTest {

    private static final String BASE_URL = "https://generativelanguage.test";
    private static final String MODEL = "gemini-3.8-flash";
    private static final String URL = BASE_URL + "/v1beta/models/" + MODEL + ":generateContent";
    private static final String API_KEY = "AIza-unit-test-key";
    private static final LlmProperties LLM =
            new LlmProperties("unset", "claude-sonnet-5-5", "low", Duration.ofSeconds(10), 1, 4096);
    private static final GeminiProperties GEMINI = new GeminiProperties(BASE_URL, API_KEY, MODEL);
    private static final ExplanationContext CONTEXT = new ExplanationContext(
            "임차인 [이름]은 보증금 반환을 청구할 수 없다.", "HIGH", "RISK_CANDIDATE",
            List.of(new EvidenceHit(1, 11, "LAW", "주택임대차보호법", "제3조", "보증금 반환 근거", "", 0.8)));

    private MockRestServiceServer server;
    private GeminiLlmClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GeminiLlmClient(builder.build(), LLM, GEMINI);
    }

    @Test
    @DisplayName("FR-EXP-01·03 구조화 JSON 스키마로 요청하고 설명·수정 문구·모델 버전을 초안으로 돌려준다")
    void sendsStructuredRequestAndMapsResponse() {
        StringBuilder sent = new StringBuilder();
        String responseBody = """
                {
                  "modelVersion": "gemini-3.8-flash",
                  "candidates": [{
                    "finishReason": "STOP",
                    "content": {
                      "parts": [
                        {"text": "생각 과정", "thought": true},
                        {"text": "{\\"text\\":\\"  쉬운 설명  \\",\\"suggestion\\":\\"수정 문구\\"}"}
                      ]
                    }
                  }]
                }
                """;
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andExpect(request -> {
                    assertThat(request.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
                    sent.append(((MockClientHttpRequest) request).getBodyAsString(StandardCharsets.UTF_8));
                })
                .andRespond(withSuccess(responseBody, MediaType.APPLICATION_JSON));

        ExplanationDraft draft = client.explain(CONTEXT);

        assertThat(draft).isEqualTo(new ExplanationDraft("쉬운 설명", "수정 문구", "gemini-3.8-flash", "exp-v1"));
        assertThat(sent.toString())
                .contains("\"responseMimeType\":\"application/json\"")
                .contains("\"responseJsonSchema\"")
                .contains("\"maxOutputTokens\":4096")
                .contains("\"thinkingLevel\":\"low\"")
                .contains("임차인 [이름]은 보증금 반환을 청구할 수 없다.")
                .contains("주택임대차보호법");
        server.verify();
    }

    private static final String SEARCH_CALL = """
            {"candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
              {"functionCall":{"id":"call-1","name":"search_law","args":{"query":"보증금 반환","doc_type":"LAW"}},
               "thoughtSignature":"sig-abc"}]}}]}
            """;
    private static final String FINAL_ANSWER = """
            {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"text\\":\\"설명\\",\\"suggestion\\":\\"제안\\"}"}]}}]}
            """;

    @Test
    @DisplayName("FR-EXP-02 첫 요청은 검색을 강제하고, 도구 결과와 thoughtSignature를 돌려준 뒤 JSON 설명을 받는다")
    void searchesLawThroughFunctionCalling() {
        List<String> sent = new ArrayList<>();
        for (String response : List.of(SEARCH_CALL, FINAL_ANSWER)) {
            server.expect(requestTo(URL))
                    .andExpect(request -> sent.add(((MockClientHttpRequest) request).getBodyAsString(StandardCharsets.UTF_8)))
                    .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        }
        List<String> searched = new ArrayList<>();

        ExplanationDraft draft = client.explain(CONTEXT, (query, docType) -> {
            searched.add(query + "/" + docType);
            return List.of(new EvidenceHit(2, 22, "LAW", "주택임대차보호법", "제6조의3", "갱신요구권 조문", "", 0.9));
        });

        assertThat(draft).isEqualTo(new ExplanationDraft("설명", "제안", MODEL, "exp-v2"));
        assertThat(searched).containsExactly("보증금 반환/LAW");
        assertThat(sent.get(0))
                .contains("\"functionDeclarations\"", "\"mode\":\"ANY\"", "search_law")
                .doesNotContain("responseJsonSchema");
        assertThat(sent.get(1))
                .contains("\"mode\":\"AUTO\"", "\"responseJsonSchema\"")
                .contains("\"thoughtSignature\":\"sig-abc\"")
                .contains("\"functionResponse\"", "\"id\":\"call-1\"", "갱신요구권 조문");
        server.verify();
    }

    @Test
    @DisplayName("FR-EXP-02 검색이 한도를 넘게 반복되면 마지막 요청은 도구를 막고, 그래도 답이 없으면 503이다")
    void stopsRepeatedSearches() {
        List<String> sent = new ArrayList<>();
        server.expect(ExpectedCount.times(GeminiLlmClient.MAX_SEARCH_ROUNDS + 1), requestTo(URL))
                .andExpect(request -> sent.add(((MockClientHttpRequest) request).getBodyAsString(StandardCharsets.UTF_8)))
                .andRespond(withSuccess(SEARCH_CALL, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.explain(CONTEXT, (query, docType) -> List.of()))
                .isExactlyInstanceOf(LlmException.class);

        assertThat(sent.get(sent.size() - 1)).contains("\"mode\":\"NONE\"");
        server.verify();
    }

    @Test
    @DisplayName("FR-EXP-01 API 키가 비어 있거나 unset이면 외부 호출 없이 503 LLM_UNAVAILABLE이다")
    void rejectsMissingApiKey() {
        GeminiLlmClient unconfigured = new GeminiLlmClient(
                RestClient.builder().baseUrl(BASE_URL).build(),
                LLM,
                new GeminiProperties(BASE_URL, "unset", MODEL));

        assertThatThrownBy(() -> unconfigured.explain(CONTEXT))
                .isInstanceOfSatisfying(LlmException.class, exception -> {
                    assertThat(exception.status()).isEqualTo(503);
                    assertThat(exception.code()).isEqualTo("LLM_UNAVAILABLE");
                });
    }

    @Test
    @DisplayName("FR-EXP-01 안전 차단·토큰 초과·비어 있는 문구·비JSON 응답은 503 LLM_UNAVAILABLE이다")
    void rejectsUnusableResponses() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"SAFETY","content":{"parts":[]}}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        server.verify();

        server.reset();
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"{\\"text\\":\\"a\\",\\"suggestion\\":\\"b\\"}"}]}}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        server.verify();

        server.reset();
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"text\\":\\"설명\\",\\"suggestion\\":\\" \\"}"}]}}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        server.verify();

        server.reset();
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"JSON 아님"}]}}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        server.verify();
    }

    @Test
    @DisplayName("FR-EXP-01 일시적 503 오류는 재시도해 성공하면 초안을 돌려주고, 400은 바로 실패한다")
    void retriesServerErrorAndFailsFastOnBadRequest() {
        server.expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"status\":\"UNAVAILABLE\"}}"));
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"text\\":\\"설명\\",\\"suggestion\\":\\"제안\\"}"}]}}]}
                        """, MediaType.APPLICATION_JSON));

        ExplanationDraft draft = client.explain(CONTEXT);
        assertThat(draft.text()).isEqualTo("설명");
        server.verify();

        server.reset();
        server.expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"status\":\"INVALID_ARGUMENT\"}}"));
        assertThatThrownBy(() -> client.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        server.verify();
    }

    @Test
    @DisplayName("TC-EXP-013 소켓 시간 초과는 504 LLM_TIMEOUT, 그 밖의 연결 실패는 503 LLM_UNAVAILABLE이다")
    void mapsTimeoutAndIoFailures() {
        RestClient.Builder noRetryBuilder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer noRetryServer = MockRestServiceServer.bindTo(noRetryBuilder).build();
        LlmProperties noRetryLlm = new LlmProperties("unset", "claude-sonnet-5-5", "low", Duration.ofSeconds(10), 0, 4096);
        GeminiLlmClient noRetryClient = new GeminiLlmClient(noRetryBuilder.build(), noRetryLlm, GEMINI);

        noRetryServer.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("read timed out")));
        assertThatThrownBy(() -> noRetryClient.explain(CONTEXT))
                .isInstanceOfSatisfying(LlmTimeoutException.class, exception -> {
                    assertThat(exception.status()).isEqualTo(504);
                    assertThat(exception.code()).isEqualTo("LLM_TIMEOUT");
                });
        noRetryServer.verify();

        noRetryServer.reset();
        noRetryServer.expect(requestTo(URL)).andRespond(withException(new IOException("connection reset")));
        assertThatThrownBy(() -> noRetryClient.explain(CONTEXT)).isExactlyInstanceOf(LlmException.class);
        noRetryServer.verify();
    }
}
