package ac.mju.contractcheck.client;

/**
 * OCR 텍스트에 삭제·띄어쓰기 태그를 다는 LLM 통로다. 모델은 글자를 새로 쓰지 않고 태그만 달아 되돌려 준다.
 * 반드시 마스킹이 끝난 텍스트만 넘긴다. 트랜잭션 밖에서 부르고, 구현체는 본문을 로그에 남기지 않는다.
 */
public interface TextTaggingClient {

    /**
     * 텍스트에 {@code <del>…</del>}와 {@code <ws/>} 태그를 단 결과를 돌려준다. 결과의 검증은 호출한 쪽이 한다.
     *
     * @throws LlmTimeoutException 제한 시간 안에 답이 오지 않을 때
     * @throws LlmException 거절, 빈 응답, 인증·서버 오류 등 그 밖의 실패
     */
    String tag(String maskedText);
}
