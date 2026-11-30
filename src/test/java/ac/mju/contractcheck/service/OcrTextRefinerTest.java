package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
        when(client.tag("임대인은임차인에게 ▒▒보증금을 반환한다.", 1))
                .thenReturn("임대인은<ws/>임차인에게 <del>▒▒</del>보증금을 반환한다.");

        assertThat(refiner().refine("임대인은임차인에게 ▒▒보증금을 반환한다.")).isEqualTo("임대인은 임차인에게 보증금을 반환한다.");
        verify(client, times(1)).tag(anyString(), anyInt());
    }

    @Test
    @DisplayName("거절된 응답은 태그를 제대로 단 응답이 올 때까지 다시 요청한다")
    void retriesUntilTagged() {
        when(client.tag("가나 다라", 1)).thenReturn("가나다라");
        when(client.tag("가나 다라", 2)).thenThrow(new LlmException("거절"));
        when(client.tag("가나 다라", 3)).thenReturn("가나 다라");
        when(client.tag("가나 다라", 4)).thenReturn("가나<del> </del>다라");

        assertThat(refiner().refine("가나 다라")).isEqualTo("가나다라");
        verify(client, times(4)).tag(anyString(), anyInt());
    }

    @Test
    @DisplayName("10번 모두 모델이 글자를 바꾸면 원문을 쓴다(환각 차단)")
    void givesUpAfterMaxAttempts() {
        when(client.tag(eq("보증금은 오백만원이다"), anyInt())).thenReturn("보증금은 <ws/>오천만원이다");

        assertThat(refiner().refine("보증금은 오백만원이다")).isEqualTo("보증금은 오백만원이다");
        verify(client, times(OcrTextRefiner.MAX_ATTEMPTS)).tag(anyString(), anyInt());
        assertThat(OcrTextRefiner.MAX_ATTEMPTS).isEqualTo(10);
    }

    @Test
    @DisplayName("시간 초과는 다시 요청하지 않고 원문을 쓰며 예외를 내보내지 않는다")
    void stopsOnTimeout() {
        when(client.tag("가나다", 1)).thenThrow(new LlmTimeoutException("시간 초과", null));

        assertThat(refiner().refine("가나다")).isEqualTo("가나다");
        verify(client, times(1)).tag(anyString(), anyInt());
    }

    @Test
    @DisplayName("호출 실패가 3번 이어지면 더 요청하지 않고 원문을 쓴다")
    void fallsBackOnFailure() {
        when(client.tag(eq("라마바"), anyInt())).thenThrow(new LlmException("거절"));

        assertThat(refiner().refine("라마바")).isEqualTo("라마바");
        verify(client, times(OcrTextRefiner.MAX_CONSECUTIVE_FAILURES)).tag(anyString(), anyInt());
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
        verify(client, never()).tag(anyString(), anyInt());
    }

    @Test
    @DisplayName("긴 텍스트는 줄 경계에서 덩어리로 나누고, 끝내 어긋난 덩어리만 원문으로 둔다")
    void chunksAndIsolatesFailures() {
        String first = "가".repeat(400) + "\n";
        String second = "나".repeat(400) + "\n";
        String text = first + second;
        assertThat(OcrTextRefiner.chunks(text)).containsExactly(first, second);
        assertThat(String.join("", OcrTextRefiner.chunks(text))).isEqualTo(text);

        when(client.tag(eq(first), anyInt())).thenReturn("가".repeat(200) + "<ws/>" + "가".repeat(200) + "\n");
        when(client.tag(eq(second), anyInt())).thenReturn("엉뚱한 응답");

        assertThat(refiner().refine(text)).isEqualTo("가".repeat(200) + " " + "가".repeat(200) + "\n" + second);
    }
}
