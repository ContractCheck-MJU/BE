package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ac.mju.contractcheck.client.LlmException;
import ac.mju.contractcheck.client.LlmTimeoutException;
import ac.mju.contractcheck.client.TextTaggingClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class OcrTextRefinerTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<TextTaggingClient> provider = mock(ObjectProvider.class);

    private final TextTaggingClient client = mock(TextTaggingClient.class);

    private OcrTextRefiner refiner() {
        when(provider.getIfAvailable()).thenReturn(client);
        return new OcrTextRefiner(provider);
    }

    @Test
    @DisplayName("태그를 반영한다: 삭제 태그 내용은 지우고 띄어쓰기 태그는 공백으로 바꾼다")
    void appliesTags() {
        when(client.tag("임대인은임차인에게 ▒▒보증금을 반환한다.")).thenReturn("임대인은<ws/>임차인에게 <del>▒▒</del>보증금을 반환한다.");

        assertThat(refiner().refine("임대인은임차인에게 ▒▒보증금을 반환한다.")).isEqualTo("임대인은 임차인에게 보증금을 반환한다.");
    }

    @Test
    @DisplayName("모델이 글자를 바꾼 응답은 버리고 원문을 쓴다(환각 차단)")
    void rejectsHallucination() {
        when(client.tag("보증금은 오백만원이다")).thenReturn("보증금은 오천만원이다");

        assertThat(refiner().refine("보증금은 오백만원이다")).isEqualTo("보증금은 오백만원이다");
    }

    @Test
    @DisplayName("호출이 실패하면(시간 초과 포함) 원문을 쓰고 예외를 내보내지 않는다")
    void fallsBackOnFailure() {
        when(client.tag("가나다")).thenThrow(new LlmTimeoutException("시간 초과", null));
        assertThat(refiner().refine("가나다")).isEqualTo("가나다");

        when(client.tag("라마바")).thenThrow(new LlmException("거절"));
        assertThat(refiner().refine("라마바")).isEqualTo("라마바");
    }

    @Test
    @DisplayName("태깅 클라이언트가 없으면 호출 없이 원문을 쓴다")
    void withoutClient() {
        when(provider.getIfAvailable()).thenReturn(null);

        assertThat(new OcrTextRefiner(provider).refine("원문")).isEqualTo("원문");
    }

    @Test
    @DisplayName("원문에 태그와 같은 글자가 있으면 그 덩어리는 모델에 보내지 않는다")
    void skipsChunkThatLooksLikeTag() {
        OcrTextRefiner refiner = refiner();

        assertThat(refiner.refine("a <del> b")).isEqualTo("a <del> b");
        verify(client, never()).tag(anyString());
    }

    @Test
    @DisplayName("긴 텍스트는 줄 경계에서 덩어리로 나누고, 어긋난 덩어리만 원문으로 둔다")
    void chunksAndIsolatesFailures() {
        String line = "가".repeat(900) + "\n";
        String text = line + line + line;
        assertThat(OcrTextRefiner.chunks(text)).hasSize(3).allSatisfy(chunk -> assertThat(chunk).isEqualTo(line));
        assertThat(String.join("", OcrTextRefiner.chunks(text))).isEqualTo(text);

        when(client.tag(line)).thenReturn("가".repeat(450) + "<ws/>" + "가".repeat(450) + "\n", "엉뚱한 응답", line);
        String refined = refiner().refine(text);

        assertThat(refined).isEqualTo("가".repeat(450) + " " + "가".repeat(450) + "\n" + line + line);
    }
}
