package ac.mju.contractcheck.dto.explanation;

import static org.assertj.core.api.Assertions.assertThat;

import ac.mju.contractcheck.domain.CitationDocument;
import ac.mju.contractcheck.domain.Explanation;
import ac.mju.contractcheck.domain.ExplanationCitation;
import ac.mju.contractcheck.domain.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExplanationResponseTest {

    @Test
    @DisplayName("FR-EXP-02 인용에 문서의 제목·번호·링크·본문을 붙이고, 긴 본문은 자르며, 없는 문서는 빈 값이다")
    void attachesCitationDocuments() {
        Explanation explanation = new Explanation(1, 2, new UserId(3), "설명", "제안", "model", "exp-v2", Instant.now(),
                List.of(new ExplanationCitation("PRECEDENT", 10, 0.7), new ExplanationCitation("LAW", 11, 0.6)));
        String longContent = "가".repeat(ExplanationResponse.MAX_CONTENT_LENGTH + 1);

        ExplanationResponse response = ExplanationResponse.from(explanation,
                Map.of(10L, new CitationDocument(10, "보증금반환", "97다537", "https://law.test/10", longContent)));

        ExplanationResponse.Citation found = response.citations().get(0);
        assertThat(found.title()).isEqualTo("보증금반환");
        assertThat(found.ref()).isEqualTo("97다537");
        assertThat(found.url()).isEqualTo("https://law.test/10");
        assertThat(found.text()).hasSize(ExplanationResponse.MAX_CONTENT_LENGTH + 1).endsWith("…");
        assertThat(response.citations().get(1))
                .isEqualTo(new ExplanationResponse.Citation("LAW", 11, 0.6, "", "", "", ""));
    }
}
