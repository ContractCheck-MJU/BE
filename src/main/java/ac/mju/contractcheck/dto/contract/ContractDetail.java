package ac.mju.contractcheck.dto.contract;

import ac.mju.contractcheck.domain.ClauseSplitter;
import ac.mju.contractcheck.domain.Contract;

/**
 * analysisId는 가장 최근에 접수된 분석의 ID이고, 분석한 적이 없으면 null이다.
 * maskedText는 마스킹한 본문(첫 조~특약)과 그 밖 구간의 날짜다. 일정 날짜를 뽑는 데 쓴다.
 */
public record ContractDetail(
        long contractId, String title, String contractType, String status, String createdAt, Long analysisId,
        String maskedText) {
    private static final ClauseSplitter SPLITTER = new ClauseSplitter();

    public static ContractDetail from(Contract contract, Long analysisId) {
        return new ContractDetail(
                contract.id(), contract.title(), contract.contractType(), contract.status().name(),
                contract.createdAt().toString(), analysisId, SPLITTER.sharedText(contract.maskedText()));
    }
}
