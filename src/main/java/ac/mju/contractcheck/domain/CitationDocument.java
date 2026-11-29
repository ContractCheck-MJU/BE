package ac.mju.contractcheck.domain;

/**
 * 인용한 법령·판례 문서(legal_documents 한 행)의 화면 표시용 내용.
 *
 * @param title 법령 조문명이나 사건명
 * @param ref 조문 번호나 사건 번호. 없으면 빈 문자열이다.
 * @param url 원문 출처 URL. 없으면 빈 문자열이다.
 * @param content 문서 본문. 없으면 빈 문자열이다.
 */
public record CitationDocument(long documentId, String title, String ref, String url, String content) {}
