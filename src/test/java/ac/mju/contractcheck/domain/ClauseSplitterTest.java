package ac.mju.contractcheck.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 근거: 스펙시트 'TC-계약서업로드' TC-UPL-010~012, 'AI·RAG 파이프라인' 3단계(조항 분할). */
class ClauseSplitterTest {

    private final ClauseSplitter splitter = new ClauseSplitter();

    @Test
    @DisplayName("TC-UPL-010: 제N조 패턴은 조항 3개로 나뉘고 no=1~3, title=\"제1조(목적)\" 등으로 분리된다")
    void splitsByArticleMarkers() {
        String text = "제1조(목적) 본 계약은 임대차에 관한 사항을 정한다. "
                + "제2조(보증금) 보증금은 1억원으로 한다. "
                + "제3조(계약기간) 계약기간은 2년으로 한다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.paragraphFallback()).isFalse();
        assertThat(result.clauses()).extracting(ClauseDraft::no).containsExactly(1, 2, 3);
        assertThat(result.clauses()).extracting(ClauseDraft::title)
                .containsExactly("제1조(목적)", "제2조(보증금)", "제3조(계약기간)");
        assertThat(result.clauses().get(1).text()).contains("보증금은 1억원으로 한다.");
        assertThat(result.clauses().get(1).text()).doesNotContain("계약기간");
    }

    @Test
    @DisplayName("TC-UPL-010: 줄바꿈으로 구분된 조항도 같은 결과로 나뉜다")
    void splitsArticlesOnSeparateLines() {
        String text = "제1조(목적)\n본 계약은 임대차에 관한 사항을 정한다.\n\n제2조(보증금)\n보증금은 1억원으로 한다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).extracting(ClauseDraft::title).containsExactly("제1조(목적)", "제2조(보증금)");
    }

    @Test
    @DisplayName("TC-UPL-011: 공백이 들어간 \"제 1 조\"도 조항 시작으로 인식한다")
    void recognizesSpacedArticleMarker() {
        SplitClauses<ClauseDraft> result = splitter.split("제 1 조(목적) 목적 조항이다. 제 2 조(보증금) 보증금 조항이다.");

        assertThat(result.clauses()).hasSize(2);
        assertThat(result.clauses().get(0).title()).isEqualTo("제 1 조(목적)");
    }

    @Test
    @DisplayName("TC-UPL-011: \"제5조의2\"는 제5조와 별도 조항이다")
    void articleWithBranchNumberIsSeparate() {
        SplitClauses<ClauseDraft> result = splitter.split("제5조(해지) 해지 조항이다. 제5조의2(특약) 특약 조항이다.");

        assertThat(result.clauses()).extracting(ClauseDraft::title).containsExactly("제5조(해지)", "제5조의2(특약)");
    }

    @Test
    @DisplayName("TC-UPL-011: 본문 중 \"제3조에 따라\" 같은 참조는 분할하지 않는다")
    void doesNotSplitOnReferences() {
        String text = "제3조(수리) 수리 조항이다.\n제4조(비용) 수리비는 제3조에 따라 임대인이 부담한다. "
                + "제3조에 의한 비용은 별도로 정산한다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).extracting(ClauseDraft::title).containsExactly("제3조(수리)", "제4조(비용)");
        assertThat(result.clauses().get(1).text()).contains("제3조에 따라").contains("제3조에 의한");
    }

    @Test
    @DisplayName("TC-UPL-011: 본문 중 괄호 제목이 붙은 참조(\"제3조(수리)에 따라\")도 분할하지 않는다")
    void doesNotSplitOnReferencesWithParenthesizedTitle() {
        String text = "제3조(수리) 수리 조항이다. 제4조(비용) 비용은 제3조(수리)에 따라 정한다. 제5조(해지) 해지 조항이다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).extracting(ClauseDraft::title).containsExactly("제3조(수리)", "제4조(비용)", "제5조(해지)");
        assertThat(result.clauses().get(1).text()).contains("제3조(수리)에 따라");
    }

    @Test
    @DisplayName("TC-UPL-011: 제N조가 없는 문서는 \"1.\", \"2)\" 번호 줄마다 조항이 된다")
    void splitsByNumberedLinesWhenNoArticles() {
        String text = "1. 임대인은 보증금을 반환한다.\n2) 임차인은 차임을 낸다.\n3. 계약은 서면으로 한다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.paragraphFallback()).isFalse();
        assertThat(result.clauses()).hasSize(3);
        assertThat(result.clauses().get(1).text()).contains("차임을 낸다");
    }

    @Test
    @DisplayName("TC-UPL-011: [특약사항] 하위 번호마다 개별 조항이 된다")
    void splitsSpecialTermsByNumber() {
        String text = "제1조(목적) 목적 조항이다. 제2조(보증금) 보증금 조항이다. "
                + "[특약사항] 1. 반려동물 금지 2. 흡연 금지 3. 야간 소음 금지";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).hasSize(5);
        assertThat(result.clauses().subList(2, 5)).extracting(ClauseDraft::text)
                .containsExactly("1. 반려동물 금지", "2. 흡연 금지", "3. 야간 소음 금지");
    }

    private static final String OCR_TAIL = "본 계약을 증명하기 위하여 계약 당사자가 이의 없음을 확인하고 각각 서명 • 날인 후 1통씩 보\n"
            + "관한다.\n"
            + "2000년 01월 01일\n"
            + "주민등록번호\n"
            + "서명및날인 (인)";

    private static String ocrContract(String specialHeader, String accountLine) {
        return "제 8 조 (중개보수) 중개보수는 거래가액의 0.4%로 한다.\n"
                + "제 9 조 (중개대상물확인 • 설명서 교부 등) 개업공인중개사는 설명서를 교부한다.\n"
                + specialHeader + " 1. 임대인은 전입신고에 협조한다.\n"
                + "2. 주차는 세대당 1대 무료로 한다.\n"
                + "3. 입주 전 설비 하자는 임대인이 수선한다.\n"
                + "4. 중도 해약 시 신규 임차인 입주 시까지 차임을 부담한다.\n"
                + accountLine + "\n"
                + OCR_TAIL;
    }

    private static void assertOcrSpecialTerms(String text, String header) {
        List<ClauseDraft> clauses = new ClauseSplitter().split(text).clauses();

        assertThat(clauses).extracting(ClauseDraft::title).containsExactly(
                "제 8 조 (중개보수)", "제 9 조 (중개대상물확인 • 설명서 교부 등)", "", "", "", "", "계좌번호", "맺음말", "서명란");
        assertThat(clauses.get(1).text()).doesNotContain("특약").doesNotContain("1. 임대인");
        assertThat(clauses.subList(2, 6)).extracting(clause -> clause.text().substring(0, 2))
                .containsExactly("1.", "2.", "3.", "4.");
        assertThat(clauses.get(5).text()).isEqualTo("4. 중도 해약 시 신규 임차인 입주 시까지 차임을 부담한다.");
        assertThat(clauses.get(6).text()).contains("계좌번호").doesNotContain("본 계약을 증명");
        assertThat(clauses.get(7).text()).startsWith("본 계약을 증명").endsWith("2000년 01월 01일");
        assertThat(clauses.get(8).text()).isEqualTo("주민등록번호\n서명및날인 (인)");
        String joined = clauses.stream().map(ClauseDraft::text).reduce("", String::concat);
        assertThat(joined.replaceAll("\\s", ""))
                .isEqualTo(text.replaceFirst(header, "").replaceAll("\\s", ""));
    }

    @Test
    @DisplayName("TC-UPL-011: OCR의 \"특약사항 1.\" 한 줄 표시도 특약 번호마다 나누고, 계좌·맺음말·서명란은 각각 별도 조항으로 남긴다")
    void splitsInlineSpecialTermsHeaderFromOcr() {
        String text = ocrContract("특약사항", "계좌번호: 가상은행 000-00-000000 (예금주: 홍길동)");

        assertOcrSpecialTerms(text, "특약사항");
    }

    @Test
    @DisplayName("TC-UPL-011: 마스킹된 텍스트([계좌번호], [이름])에서도 같은 결과로 나뉜다")
    void splitsInlineSpecialTermsInMaskedText() {
        assertOcrSpecialTerms(ocrContract("특약사항", "계좌번호: [계좌번호] (예금주: [이름])"), "특약사항");
        assertOcrSpecialTerms(ocrContract("특약사항", "[계좌번호] (예금주: [이름])"), "특약사항");
    }

    @Test
    @DisplayName("TC-UPL-011: OCR 띄어쓰기 변형 \"특약 사항 1.\"도 특약 표시로 본다")
    void splitsSpacedInlineSpecialTermsHeader() {
        assertOcrSpecialTerms(ocrContract("특약 사항", "계좌번호: 가상은행 000-00-000000"), "특약 사항");
    }

    @Test
    @DisplayName("TC-UPL-011: OCR이 특약 번호 \"2.\"를 \"결.\"로 읽어도 다음 번호가 3이면 빠진 2번으로 보고 나눈다")
    void recoversGarbledSpecialTermNumber() {
        String text = ocrContract("특약사항", "계좌번호: [계좌번호]").replace("\n2. 주차", "\n결. 주차");

        List<ClauseDraft> clauses = splitter.split(text).clauses();

        assertThat(clauses).hasSize(9);
        assertThat(clauses.subList(2, 6)).extracting(clause -> clause.text().substring(0, 2))
                .containsExactly("1.", "결.", "3.", "4.");
        assertThat(clauses.get(2).text()).doesNotContain("주차");
    }

    @Test
    @DisplayName("TC-UPL-011: 특약 본문이 줄바꿈되어 날짜나 \"계좌\"로 시작해도 거기서 자르지 않는다")
    void keepsWrappedSpecialTermLines() {
        String text = ocrContract("특약사항", "계좌번호: [계좌번호]")
                .replace("1. 임대인은 전입신고에", "1. 임대인은\n2000년 01월 31일까지 도배를 마치고 지정\n계좌 이체로 정산하며 전입신고에");

        List<ClauseDraft> clauses = splitter.split(text).clauses();

        assertThat(clauses).hasSize(9);
        assertThat(clauses.get(2).text()).startsWith("1.").contains("2000년 01월 31일까지", "계좌 이체").endsWith("협조한다.");
        assertThat(clauses.get(6).text()).startsWith("계좌번호");
    }

    @Test
    @DisplayName("TC-UPL-011: 본문 중 \"특약사항에 따른다\", \"특약사항 제1호\" 같은 참조는 분할하지 않는다")
    void doesNotSplitOnSpecialTermsReferences() {
        String text = "제9조(기타) 정하지 않은 사항은 특약사항에 따른다.\n특약사항 제1호를 우선 적용한다.\n"
                + "특약사항에 따라 1. 항목을 정한다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).hasSize(1);
        assertThat(result.clauses().get(0).text()).isEqualTo(text);
    }

    @Test
    @DisplayName("특약 표시 뒤 긴 공백이 있어도 빠르게 분할한다")
    void handlesLongWhitespaceQuickly() {
        String text = "제1조(목적) 목적이다.\n특약사항" + " ".repeat(50_000) + "x\n" + "\t".repeat(50_000) + "1.";

        long started = System.nanoTime();
        splitter.split(text);

        assertThat(System.nanoTime() - started).isLessThan(2_000_000_000L);
    }

    @Test
    @DisplayName("TC-UPL-011: 제N조 안의 하위 번호나 금액의 소수점은 분할하지 않는다")
    void doesNotSplitNumbersInsideArticle() {
        String text = "제1조(보증금)\n1. 보증금은 1.5억원으로 한다.\n2. 보증금은 계약 시 지급한다.\n제2조(기간) 기간은 2년이다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.clauses()).extracting(ClauseDraft::title).containsExactly("제1조(보증금)", "제2조(기간)");
        assertThat(result.clauses().get(0).text()).contains("1.5억원").contains("2. 보증금은 계약 시 지급한다.");
    }

    @Test
    @DisplayName("TC-UPL-012: 조항 패턴이 하나도 없으면 문단 단위로 대체 분할하고 대체 분할 표시를 한다")
    void fallsBackToParagraphs() {
        String text = "첫째 문단입니다.\n\n둘째 문단입니다.\n\n셋째 문단입니다.\n\n넷째 문단입니다.\n\n다섯째 문단입니다.\n\n여섯째 문단입니다.";

        SplitClauses<ClauseDraft> result = splitter.split(text);

        assertThat(result.paragraphFallback()).isTrue();
        assertThat(result.clauses()).hasSize(6);
        assertThat(result.clauses()).extracting(ClauseDraft::no).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(result.clauses().get(5).text()).isEqualTo("여섯째 문단입니다.");
    }

    @Test
    @DisplayName("첫 조항 앞의 문구(당사자 표시 등)는 버리지 않고 제목 없는 첫 조항으로 남긴다")
    void keepsPreambleBeforeFirstArticle() {
        SplitClauses<ClauseDraft> result = splitter.split("부동산 임대차 계약서\n제1조(목적) 목적 조항이다.");

        assertThat(result.clauses()).hasSize(2);
        assertThat(result.clauses().get(0).title()).isEmpty();
        assertThat(result.clauses().get(0).text()).isEqualTo("부동산 임대차 계약서");
        assertThat(result.clauses().get(1).title()).isEqualTo("제1조(목적)");
    }

    private static final String OCR_HEAD = "부동산임 대 차 계 약 서\n口 전세 •월세\n"
            + "임대인과 임차인 쌍방은 아래 표시 부동산에 관하여 다음과 같이 계약을 제결한다. 1. 부동산의 표시\n"
            + "소재지\n[주소]\n41.68 m2\n";

    @ParameterizedTest
    @ValueSource(strings = {
            "2. 계약내용 제 1 조 (목적) ", "2.계약내용 제1조(목적) ", "2. 계약 내용\n제 1 조 (목적) "})
    @DisplayName("TC-UPL-011: 제1조 앞의 머리말과 부동산의 표시를 나누고 \"2. 계약내용\" 표제만 있는 구간은 남기지 않는다")
    void splitsDocumentHead(String articleStart) {
        List<ClauseDraft> clauses = splitter.split(OCR_HEAD + articleStart + "임대차에 관하여 약정한다.").clauses();

        assertThat(clauses).extracting(ClauseDraft::title).element(0).isEqualTo("");
        assertThat(clauses).hasSize(3);
        assertThat(clauses.get(0).text()).startsWith("부동산임").endsWith("계약을 제결한다.");
        assertThat(clauses.get(1).title()).isEqualTo("부동산의 표시");
        assertThat(clauses.get(1).text()).startsWith("1. 부동산의 표시").endsWith("41.68 m2");
        assertThat(clauses.get(2).title()).startsWith("제");
        assertThat(clauses.get(2).text()).endsWith("약정한다.");
    }

    @Test
    @DisplayName("TC-UPL-011: 특약이 없어도 맺음말과 서명란은 마지막 조에서 나눈다")
    void splitsClosingWithoutSpecialTerms() {
        String text = "제1조(목적) 목적이다.\n본 계약을 증명하기 위하여 각각 서명 후 보\n관한다.\n2000년 11= 19P\n[주소]\n[서명란]";

        List<ClauseDraft> clauses = splitter.split(text).clauses();

        assertThat(clauses).extracting(ClauseDraft::title).containsExactly("제1조(목적)", "맺음말", "서명란");
        assertThat(clauses.get(1).text()).endsWith("2000년 11= 19P");
        assertThat(clauses.get(2).text()).isEqualTo("[주소]\n[서명란]");
    }

    @Test
    @DisplayName("TC-UPL-011: 조항 안에서 가리키는 \"1. 부동산의 표시\"와 \"본 계약을 증명\"은 나누지 않는다")
    void keepsHeadingReferencesInsideArticles() {
        String text = "제1조(목적) 위 1. 부동산의 표시와 2. 계약내용 에 따른다.\n제2조(효력) 당사자는 본 계약을 증명할 서류를 둔다.";

        assertThat(splitter.split(text).clauses()).extracting(ClauseDraft::title)
                .containsExactly("제1조(목적)", "제2조(효력)");
    }

    @Test
    @DisplayName("본문은 첫 조부터 특약 끝까지이고 머리말·부동산의 표시·계좌번호·맺음말·서명란은 빠진다")
    void bodyKeepsArticlesAndSpecialTermsOnly() {
        String text = OCR_HEAD + "2. 계약내용 " + ocrContract("특약사항", "계좌번호: [계좌번호] (예금주: [이름])");

        String body = splitter.body(text);

        assertThat(body).startsWith("제 8 조").endsWith("차임을 부담한다.")
                .doesNotContain("부동산의 표시", "계약내용", "계좌번호", "본 계약을 증명", "서명및날인");
        assertThat(splitter.split(body).clauses()).hasSize(6);
    }

    @Test
    @DisplayName("특약이 없으면 본문은 맺음말 앞까지다")
    void bodyStopsBeforeClosing() {
        String text = "머리말\n제1조(목적) 목적이다.\n본 계약을 증명하기 위하여 서명 후 보\n관한다.\n[서명란]";

        assertThat(splitter.body(text)).isEqualTo("제1조(목적) 목적이다.");
    }

    @Test
    @DisplayName("제N조가 없는 문서는 본문을 자르지 않는다")
    void bodyKeepsDocumentWithoutArticles() {
        String text = "1. 첫째 약정\n2. 둘째 약정";

        assertThat(splitter.body(text)).isEqualTo(text);
    }

    @Test
    @DisplayName("빈 문자열이나 공백만 있으면 조항 0건이고 대체 분할도 아니다")
    void blankTextHasNoClauses() {
        assertThat(splitter.split("").clauses()).isEqualTo(List.of());
        assertThat(splitter.split("  \n \n ").paragraphFallback()).isFalse();
    }
}
