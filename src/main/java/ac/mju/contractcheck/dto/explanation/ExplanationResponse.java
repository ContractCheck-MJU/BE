package ac.mju.contractcheck.dto.explanation;

import ac.mju.contractcheck.domain.CitationDocument;
import ac.mju.contractcheck.domain.Explanation;
import ac.mju.contractcheck.domain.ExplanationCitation;
import java.util.List;
import java.util.Map;

/**
 * 설명 생성·조회 응답.
 *
 * @param text 쉬운말 설명(FR-EXP-01)
 * @param suggestion 수정 문구 제안(FR-EXP-03)
 * @param citations 근거 인용(FR-EXP-02). 유사도 높은 순이다.
 */
public record ExplanationResponse(long explanationId, String text, String suggestion, List<Citation> citations) {

    /** 인용 본문의 길이 상한(글자). 판례처럼 긴 문서는 앞부분만 주고 나머지는 원문 링크로 본다. */
    static final int MAX_CONTENT_LENGTH = 2000;

    /**
     * @param sourceType 근거 종류(LAW·PRECEDENT)
     * @param sourceId 근거 문서 id(legal_documents.id)
     * @param score 코사인 유사도(0~1)
     * @param title 법령 조문명이나 사건명. 문서를 찾지 못하면 이 값부터 text까지 빈 문자열이다.
     * @param ref 조문 번호나 사건 번호
     * @param url 원문 출처 URL
     * @param text 문서 본문. {@value #MAX_CONTENT_LENGTH}자를 넘으면 자르고 …를 붙인다.
     */
    public record Citation(
            String sourceType, long sourceId, double score, String title, String ref, String url, String text) {

        static Citation from(ExplanationCitation citation, CitationDocument document) {
            if (document == null) {
                return new Citation(citation.sourceType(), citation.sourceId(), citation.score(), "", "", "", "");
            }
            return new Citation(citation.sourceType(), citation.sourceId(), citation.score(),
                    document.title(), document.ref(), document.url(), shorten(document.content()));
        }

        private static String shorten(String content) {
            return content.length() <= MAX_CONTENT_LENGTH ? content : content.substring(0, MAX_CONTENT_LENGTH) + "…";
        }
    }

    public static ExplanationResponse from(Explanation explanation, Map<Long, CitationDocument> documents) {
        return new ExplanationResponse(
                explanation.id(),
                explanation.text(),
                explanation.suggestion(),
                explanation.citations().stream()
                        .map(citation -> Citation.from(citation, documents.get(citation.sourceId())))
                        .toList());
    }
}
