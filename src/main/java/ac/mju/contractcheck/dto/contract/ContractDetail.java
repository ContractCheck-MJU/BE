package ac.mju.contractcheck.dto.contract;

import ac.mju.contractcheck.domain.Contract;

/** analysisId는 가장 최근에 접수된 분석의 ID이고, 분석한 적이 없으면 null이다. */
public record ContractDetail(
        long contractId, String title, String contractType, String status, String createdAt, Long analysisId) {
    public static ContractDetail from(Contract contract, Long analysisId) {
        return new ContractDetail(
                contract.id(), contract.title(), contract.contractType(), contract.status().name(),
                contract.createdAt().toString(), analysisId);
    }
}
