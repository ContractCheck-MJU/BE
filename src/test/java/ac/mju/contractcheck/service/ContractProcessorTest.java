package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ac.mju.contractcheck.client.OcrClient;
import ac.mju.contractcheck.client.OcrException;
import ac.mju.contractcheck.client.OcrTimeoutException;
import ac.mju.contractcheck.client.StorageClient;
import ac.mju.contractcheck.client.TextTaggingClient;
import ac.mju.contractcheck.domain.Contract;
import ac.mju.contractcheck.domain.enums.ContractState;
import ac.mju.contractcheck.domain.enums.ContractFileType;
import ac.mju.contractcheck.domain.ContractUploaded;
import ac.mju.contractcheck.domain.OcrResult;
import ac.mju.contractcheck.domain.UserId;
import ac.mju.contractcheck.domain.PiiRule;
import ac.mju.contractcheck.repository.ContractRepository;
import ac.mju.contractcheck.repository.PiiRuleRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 업로드 뒤 OCR → 조항 분할 → 상태 전이(UPLOADED → OCR → SPLIT, 실패는 FAILED와 사유)를 외부 서비스를 가짜로 두고 확인한다.
 * 비동기 실행기는 호출한 스레드에서 바로 실행하고 재시도 대기는 0이라 결과가 결정적이다.
 */
class ContractProcessorTest {

    private static final UserId OWNER = new UserId(7);
    private static final long ID = 3;
    private static final byte[] PDF = "%PDF-1.7 test".getBytes();

    private final ContractRepository contracts = mock(ContractRepository.class);
    private final StorageClient storage = mock(StorageClient.class);
    private final OcrClient ocr = mock(OcrClient.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OcrClient> ocrProvider = mock(ObjectProvider.class);
    /** 태깅 클라이언트가 없는 구성(provider≠gemini): 정리 단계는 원문을 그대로 돌려준다. */
    private final ObjectProvider<TextTaggingClient> noTagging = mock(ObjectProvider.class);
    private final ClauseService clauseService = mock(ClauseService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private Executor executor = Runnable::run;
    private PiiMaskingService masking = new PiiMaskingService(new PiiRuleRepository(new DefaultResourceLoader(), "classpath:masking/pii-rules.yml"));
    private ContractProcessor processor;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(ocrProvider.getIfAvailable()).thenReturn(ocr);
        when(contracts.findOwned(ID, OWNER)).thenAnswer(call -> Optional.of(stored));
        when(contracts.save(any())).thenAnswer(call -> {
            stored = call.getArgument(0);
            return stored;
        });
        when(storage.get("contracts/7/k")).thenReturn(PDF);
        processor = newProcessor();
    }

    private Contract stored = new Contract(ID, OWNER, "계약", "MONTHLY", "contracts/7/k", ContractState.UPLOADED, "", Instant.now(), null);

    private ContractProcessor newProcessor() {
        return new ContractProcessor(contracts, storage, ocrProvider, clauseService, masking,
                new OcrTextRefiner(noTagging), new TransactionTemplate(transactionManager), executor, 3, Duration.ZERO);
    }

    private void upload() {
        processor.onUploaded(new ContractUploaded(OWNER, ID));
    }

    @Test
    @DisplayName("TC-UPL-006 정상: OCR 시작 표시 → 원본 읽기 → 텍스트 추출 → 조항 분할 → SPLIT 순서다")
    void successFlowEndsInSplit() {
        when(ocr.extract(PDF, ContractFileType.PDF)).thenReturn(new OcrResult("제1조(목적) 임대차에 관한 계약이다.", 1));

        upload();

        InOrder order = inOrder(contracts, storage, ocr, clauseService);
        ArgumentCaptor<Contract> saved = ArgumentCaptor.forClass(Contract.class);
        order.verify(contracts).save(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(ContractState.OCR);
        order.verify(storage).get("contracts/7/k");
        order.verify(ocr).extract(PDF, ContractFileType.PDF);
        order.verify(clauseService).split(OWNER, ID, "제1조(목적) 임대차에 관한 계약이다.");
        order.verify(contracts).save(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(ContractState.SPLIT);
        assertThat(saved.getValue().errorMessage()).isNull();
    }

    @Test
    @DisplayName("TC-UPL-014·015 OCR 원문은 마스킹해 masked_text에 저장하고, 조항도 마스킹본으로 나눠 저장한다")
    void storesMaskedTextAndSplitsMaskedText() {
        String raw = "제1조(목적) 임대인 홍길동(800101-1234567) 연락처 010-1234-5678, 국민은행 123-45-678901";
        when(ocr.extract(any(), any())).thenReturn(new OcrResult(raw, 1));

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.SPLIT);
        assertThat(stored.maskedText()).isEqualTo("제1조(목적) 임대인 [이름]([주민번호]) 연락처 [전화번호], 국민은행 [계좌번호]");
        assertThat(stored.maskedText()).doesNotContain("홍길동", "800101", "010-1234", "123-45");
        verify(clauseService).split(OWNER, ID, stored.maskedText());
    }

    @Test
    @DisplayName("FR-UPL-04 태깅 클라이언트는 마스킹본만 받고, 태그를 반영한 글이 조항에 쓰인다")
    void sendsOnlyMaskedTextToTaggingAndSplitsRefinedText() {
        TextTaggingClient tagging = mock(TextTaggingClient.class);
        when(noTagging.getIfAvailable()).thenReturn(tagging);
        when(tagging.tag(any(), anyInt())).thenAnswer(call ->
                call.<String>getArgument(0).replace("임대인은임차인", "임대인은<ws/>임차인").replace("▒", "<del>▒</del>"));
        when(ocr.extract(any(), any()))
                .thenReturn(new OcrResult("제1조(목적) 임대인은임차인 홍길동 ▒ 전화 010-1234-5678", 1));
        processor = newProcessor();

        upload();

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(tagging).tag(sent.capture(), anyInt());
        assertThat(sent.getValue()).contains("[전화번호]").doesNotContain("010-1234", "5678");
        ArgumentCaptor<String> split = ArgumentCaptor.forClass(String.class);
        verify(clauseService).split(eq(OWNER), eq(ID), split.capture());
        assertThat(split.getValue()).startsWith("제1조(목적) 임대인은 임차인").doesNotContain("▒", "5678");
        assertThat(stored.maskedText()).doesNotContain("5678");
    }

    @Test
    @DisplayName("FR-UPL-03 첫 조부터 특약까지만 태깅하고 분할하며, masked_text에는 마스킹한 전체를 보관한다")
    void sendsAndSplitsBodyOnlyButKeepsWholeMaskedText() {
        TextTaggingClient tagging = mock(TextTaggingClient.class);
        when(noTagging.getIfAvailable()).thenReturn(tagging);
        when(tagging.tag(any(), anyInt())).thenAnswer(call -> call.getArgument(0));
        when(ocr.extract(any(), any())).thenReturn(new OcrResult(
                "부동산 임대차 계약서\n1. 부동산의 표시\n소재지\n제1조(목적) 본문이다.\n특약사항 1. 흡연을 금지한다.\n"
                        + "계좌번호: 123-45-678901\n본 계약을 증명하기 위하여 서명 후 보\n관한다.\n서명및날인", 1));
        processor = newProcessor();

        upload();

        String body = "제1조(목적) 본문이다.\n특약사항 1. 흡연을 금지한다.";
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(tagging, atLeastOnce()).tag(sent.capture(), anyInt());
        assertThat(sent.getAllValues()).containsOnly(body);
        assertThat(stored.maskedText()).contains("부동산의 표시", body, "[계좌번호]", "서명및날인").doesNotContain("678901");
        verify(clauseService).split(OWNER, ID, body);
    }

    @Test
    @DisplayName("TC-UPL-014 마스킹에 실패하면 FAILED이고 사유를 남기며 조항을 저장하지 않고 masked_text도 비운다")
    void maskingFailureFailsAndStoresNothing() {
        PiiRule leaky = new PiiRule("leaky", "치환 결과에도 패턴이 남는 규칙", Pattern.compile("\\d{4}-\\d{4}"), "1234-5678", true);
        masking = new PiiMaskingService(PiiRuleRepository.of(List.of(leaky)));
        processor = newProcessor();
        when(ocr.extract(any(), any())).thenReturn(new OcrResult("제1조 번호 9999-8888", 1));

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("개인정보 보호 처리에 실패했습니다");
        assertThat(stored.maskedText()).isEmpty();
        verify(clauseService, never()).split(any(), anyLong(), any());
    }

    @Test
    @DisplayName("TC-UPL-009 텍스트가 없으면 FAILED이고 사유를 남기며 재시도·분할을 하지 않는다")
    void emptyTextFails() {
        when(ocr.extract(any(), any())).thenReturn(new OcrResult("  ", 1));

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("계약서 텍스트를 찾지 못했습니다");
        verify(ocr, times(1)).extract(any(), any());
        verify(clauseService, never()).split(any(), anyLong(), any());
    }

    @Test
    @DisplayName("TC-UPL-007 OCR이 계속 시간 초과면 3회 시도 뒤 FAILED이고 사유는 '처리 시간 초과'다")
    void timeoutAfterRetriesFails() {
        when(ocr.extract(any(), any())).thenThrow(new OcrTimeoutException("OCR 처리 시간 초과"));

        upload();

        verify(ocr, times(3)).extract(any(), any());
        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("OCR 처리 시간 초과");
        verify(clauseService, never()).split(any(), anyLong(), any());
    }

    @Test
    @DisplayName("TC-UPL-008 한 번 실패해도 재시도로 성공하면 SPLIT까지 진행한다")
    void retrySucceeds() {
        when(ocr.extract(any(), any()))
                .thenThrow(new OcrException("OCR 처리에 실패했습니다: 500"))
                .thenReturn(new OcrResult("제1조 본문", 1));

        upload();

        verify(ocr, times(2)).extract(any(), any());
        assertThat(stored.status()).isEqualTo(ContractState.SPLIT);
    }

    @Test
    @DisplayName("시간 초과가 아닌 OCR 실패가 계속되면 FAILED이고 일반 실패 사유를 남긴다")
    void persistentOcrFailure() {
        when(ocr.extract(any(), any())).thenThrow(new OcrException("OCR 처리에 실패했습니다: boom"));

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("OCR 처리에 실패했습니다");
    }

    @Test
    @DisplayName("조항 분할 저장이 실패하면 SPLIT으로 바뀌지 않고 FAILED가 된다")
    void splitFailureMarksFailed() {
        when(ocr.extract(any(), any())).thenReturn(new OcrResult("본문", 1));
        org.mockito.Mockito.doThrow(new IllegalStateException("저장 실패")).when(clauseService).split(any(), anyLong(), any());

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("계약서 처리에 실패했습니다");
    }

    @Test
    @DisplayName("OCR 구현체가 없으면(운영의 upstage 미구현) 앱은 뜨고 해당 계약만 FAILED가 된다")
    void missingOcrClientFails() {
        when(ocrProvider.getIfAvailable()).thenReturn(null);

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("OCR 서비스를 사용할 수 없습니다");
        verify(storage, never()).get(any());
    }

    @Test
    @DisplayName("이미 처리 중이거나 끝난 계약은 다시 처리하지 않는다")
    void nonUploadedContractIsSkipped() {
        stored = stored.withStatus(ContractState.SPLIT, null);

        upload();

        verify(ocr, never()).extract(any(), any());
        verify(contracts, never()).save(any());
    }

    @Test
    @DisplayName("처리 중 계약이 삭제됐으면 아무것도 하지 않는다")
    void deletedContractIsIgnored() {
        when(contracts.findOwned(ID, OWNER)).thenReturn(Optional.empty());

        upload();

        verify(storage, never()).get(any());
        verify(contracts, never()).save(any());
    }

    @Test
    @DisplayName("작업 대기열이 가득 차면 FAILED로 바꾸고 사유를 남긴다")
    void rejectedExecutionFails() {
        executor = command -> {
            throw new RejectedExecutionException("가득 참");
        };
        processor = newProcessor();

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.FAILED);
        assertThat(stored.errorMessage()).isEqualTo("요청이 많아 처리하지 못했습니다. 잠시 뒤 다시 올려 주세요");
        verify(ocr, never()).extract(any(), any());
    }

    @Test
    @DisplayName("PDF·이미지 종류는 원본의 매직바이트로 판별해 OCR에 넘긴다")
    void fileTypeIsDetectedFromContent() {
        byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0};
        when(storage.get("contracts/7/k")).thenReturn(png);
        when(ocr.extract(eq(png), eq(ContractFileType.PNG))).thenReturn(new OcrResult("제1조 본문", 1));

        upload();

        assertThat(stored.status()).isEqualTo(ContractState.SPLIT);
    }
}
