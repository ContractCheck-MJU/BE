package ac.mju.contractcheck.domain;

import java.util.List;

/**
 * 설명을 만드는 모델이 도구(function calling)로 부르는 법령·판례 검색. 구현은 서비스가 맡아 클라이언트가 저장소를 알지 않게 한다.
 */
@FunctionalInterface
public interface EvidenceSearch {

    /**
     * @param query 모델이 만든 검색어
     * @param docType LAW·PRECEDENT 중 하나. 전체를 찾으면 null이다.
     * @return 근거 임계값을 넘은 청크. 없으면 빈 목록이다.
     */
    List<EvidenceHit> search(String query, String docType);
}
