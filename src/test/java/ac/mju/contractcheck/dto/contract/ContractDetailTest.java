package ac.mju.contractcheck.dto.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ac.mju.contractcheck.domain.Contract;
import ac.mju.contractcheck.domain.UserId;
import ac.mju.contractcheck.domain.enums.ContractState;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContractDetailTest {

    private static Contract contract(String maskedText) {
        return new Contract(1, new UserId(1), "계약", "MONTHLY", "contracts/1/k", ContractState.SPLIT, maskedText,
                Instant.now(), null);
    }

    @Test
    @DisplayName("상세 응답의 maskedText는 본문과 본문 밖의 날짜만 담는다")
    void sharesBodyAndOutsideDatesOnly() {
        String stored = "부동산 임대차 계약서\n1. 부동산의 표시\n[주소]\n제1조(목적) 본문이다.\n특약사항 1. 흡연을 금지한다.\n"
                + "계좌번호: [계좌번호] (예금주: [이름])\n본 계약을 증명하기 위하여 서명 후 보\n관한다.\n2000년 01월 02일\n서명및날인";

        String shared = ContractDetail.from(contract(stored), null).maskedText();

        assertThat(shared).isEqualTo("제1조(목적) 본문이다.\n특약사항 1. 흡연을 금지한다.\n2000년 01월 02일");
    }

    @Test
    @DisplayName("처리 전 계약의 maskedText는 빈 문자열이다")
    void emptyBeforeProcessing() {
        assertThat(ContractDetail.from(contract(""), null).maskedText()).isEmpty();
    }
}
