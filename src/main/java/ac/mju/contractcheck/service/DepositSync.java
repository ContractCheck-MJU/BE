package ac.mju.contractcheck.service;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 입금 대기 결제를 주기적으로 확인한다. 웹훅이 오지 않거나 화면을 닫아도 지급이 끝나게 한다.
 * {@code contractcheck.toss.deposit.sync-enabled=false}이면 등록되지 않는다.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "contractcheck.toss.deposit", name = "sync-enabled", havingValue = "true", matchIfMissing = true)
public class DepositSync {

    @NonNull
    private final DepositService deposits;

    @Scheduled(
            initialDelayString = "${contractcheck.toss.deposit.sync-initial-delay:30s}",
            fixedDelayString = "${contractcheck.toss.deposit.sync-interval:30s}")
    public void sync() {
        deposits.syncWaiting();
    }
}
