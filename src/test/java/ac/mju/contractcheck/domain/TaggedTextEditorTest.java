package ac.mju.contractcheck.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TaggedTextEditorTest {

    @Test
    @DisplayName("삭제 태그 안의 내용은 지우고 바깥 글은 그대로 둔다")
    void deletesTaggedContent() {
        String original = "제1조 임대인은 ▒▒ 임차인에게 인도한다.";

        assertThat(TaggedTextEditor.apply(original, "제1조 임대인은 <del>▒▒ </del>임차인에게 인도한다."))
                .contains("제1조 임대인은 임차인에게 인도한다.");
    }

    @Test
    @DisplayName("띄어쓰기 태그는 공백 하나로 반영한다")
    void insertsSpaceAtTag() {
        assertThat(TaggedTextEditor.apply("임대인은임차인에게", "임대인은<ws/>임차인에게")).contains("임대인은 임차인에게");
    }

    @Test
    @DisplayName("이미 공백이 있는 자리의 띄어쓰기 태그는 공백을 겹치지 않는다")
    void doesNotDoubleExistingSpace() {
        assertThat(TaggedTextEditor.apply("가 나", "가<ws/> 나")).contains("가 나");
        assertThat(TaggedTextEditor.apply("가 나", "가 <ws/>나")).contains("가 나");
    }

    @Test
    @DisplayName("글자 사이에 낀 잘못된 공백은 삭제 태그로 붙인다")
    void removesWrongSpaceWithDelete() {
        assertThat(TaggedTextEditor.apply("임 대 차 계약서 입니다 확인한다", "임<del> </del>대<del> </del>차 계약서 입니다 확인한다"))
                .contains("임대차 계약서 입니다 확인한다");
    }

    @Test
    @DisplayName("태그가 없으면 원문 그대로다")
    void noTagsReturnsOriginal() {
        assertThat(TaggedTextEditor.apply("제1조(목적)\n본문", "제1조(목적)\n본문")).contains("제1조(목적)\n본문");
    }

    @Test
    @DisplayName("줄바꿈 표기(\\r\\n)가 달라도 같은 글로 본다")
    void ignoresLineEndingDifference() {
        assertThat(TaggedTextEditor.apply("가\r\n나", "가\n나")).contains("가\n나");
    }

    @Test
    @DisplayName("모델이 글자를 바꾸거나 더하면 응답을 버린다(환각 차단)")
    void rejectsChangedText() {
        assertThat(TaggedTextEditor.apply("보증금은 오백만원이다", "보증금은 오천만원이다")).isEmpty();
        assertThat(TaggedTextEditor.apply("보증금은 오백만원이다", "보증금은 오백만원이다. 추가 특약 없음")).isEmpty();
        assertThat(TaggedTextEditor.apply("보증금은 오백만원이다", "보증금은 <del>오백</del>만원이다 오백")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "책임을 지지 <del>않</del>는다",
            "보증금 <del>1000</del>만원",
            "특약 <del>①</del> 항목",
            "임대인<del> 乙 </del>확인",
            "the <del>not</del> clause",
            "가나다<del>\n</del>라마바",
            "계좌 <del>[</del>계좌번호] 확인",
            "수수료 0<del>.</del>4 로 한다",
            "수수료 40<del>%</del> 로 한다",
            "금액 <del>-</del>500 정산",
            "호실 10<del> </del>1 확인"})
    @DisplayName("글자·숫자·줄바꿈·대괄호와 숫자를 바꾸는 삭제는 그 태그만 무시한다")
    void ignoresDeletionThatChangesMeaning(String tagged) {
        String original = tagged.replace("<del>", "").replace("</del>", "");

        assertThat(TaggedTextEditor.apply(original, tagged)).contains(original);
    }

    @Test
    @DisplayName("무시한 삭제가 있어도 같은 응답의 다른 태그는 반영한다")
    void appliesOtherTagsWhenOneDeletionIsIgnored() {
        assertThat(TaggedTextEditor.apply("책임을지지 않는다 ▒", "책임을<ws/>지지 <del>않</del>는다<del> ▒</del>"))
                .contains("책임을 지지 않는다");
    }

    @ParameterizedTest
    @ValueSource(strings = {"50,<ws/>000", "1<ws/>000", "0.<ws/>4", "40<ws/>%", "2026-<ws/>08"})
    @DisplayName("숫자 표기 안의 띄어쓰기 태그는 무시한다")
    void ignoresSpaceInsideNumber(String tagged) {
        String original = tagged.replace("<ws/>", "");

        assertThat(TaggedTextEditor.apply(original, tagged)).contains(original);
    }

    @Test
    @DisplayName("응답이 앞뒤 줄바꿈을 빠뜨리거나 더해도 받아들이고 원문의 줄바꿈을 지킨다")
    void keepsOriginalSurroundingWhitespace() {
        assertThat(TaggedTextEditor.apply("가나다\n라마바\n", "가<ws/>나다\n라마바")).contains("가 나다\n라마바\n");
        assertThat(TaggedTextEditor.apply("  가나다", "가나다\n\n")).contains("  가나다");
    }

    @Test
    @DisplayName("띄어쓰기 태그가 이미 있던 공백을 대신 적혀 와도 그 공백을 지키고 받아들인다")
    void keepsSpaceReplacedByTag() {
        assertThat(TaggedTextEditor.apply("계 약 서", "계<ws/>약<ws/>서")).contains("계 약 서");
        assertThat(TaggedTextEditor.apply("가 나다라", "가<ws/>나<ws/>다라")).contains("가 나 다라");
        assertThat(TaggedTextEditor.apply("가  나 다", "가<ws/> 나<del> </del>다")).contains("가  나다");
    }

    @Test
    @DisplayName("띄어쓰기 태그로 글자나 줄바꿈이 바뀐 것까지 받아들이지는 않는다")
    void rejectsOtherChangesNextToSpaceTag() {
        assertThat(TaggedTextEditor.apply("가 나", "가<ws/>다")).isEmpty();
        assertThat(TaggedTextEditor.apply("가\n나", "가<ws/>나")).isEmpty();
        assertThat(TaggedTextEditor.apply("17", "17<ws/>일")).isEmpty();
    }

    @Test
    @DisplayName("글자의 30%를 넘게 지우면 응답을 버린다")
    void rejectsTooMuchDeletion() {
        assertThat(TaggedTextEditor.apply("▒▒▒▒▒바사아자차", "<del>▒▒▒▒▒</del>바사아자차")).isEmpty();
        assertThat(TaggedTextEditor.apply("▒▒▒라마바사아자차", "<del>▒▒▒</del>라마바사아자차")).contains("라마바사아자차");
    }

    @Test
    @DisplayName("태그 짝이 안 맞거나 겹치면 응답을 버린다")
    void rejectsMalformedTags() {
        assertThat(TaggedTextEditor.apply("가나다라", "가<del>나다라")).isEmpty();
        assertThat(TaggedTextEditor.apply("가나다라", "가나</del>다라")).isEmpty();
        assertThat(TaggedTextEditor.apply("가나다라", "<del>가<del>나</del>다</del>라")).isEmpty();
        assertThat(TaggedTextEditor.apply("가나다라", "가<b>나</b>다라")).isEmpty();
    }

    @Test
    @DisplayName("원문에 태그와 같은 글자가 있으면 모델에 맡기지 않는다")
    void cannotTagWhenOriginalLooksLikeTag() {
        assertThat(TaggedTextEditor.canTag("a <del> b")).isFalse();
        assertThat(TaggedTextEditor.canTag("")).isFalse();
        assertThat(TaggedTextEditor.canTag("제1조 본문")).isTrue();
        assertThat(TaggedTextEditor.apply("a <ws/> b", "a <ws/> b")).isEmpty();
    }
}
