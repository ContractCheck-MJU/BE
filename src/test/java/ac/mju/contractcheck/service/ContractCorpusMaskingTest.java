package ac.mju.contractcheck.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ac.mju.contractcheck.client.TextTaggingClient;
import ac.mju.contractcheck.domain.ClauseDraft;
import ac.mju.contractcheck.domain.ClauseSplitter;
import ac.mju.contractcheck.domain.SplitClauses;
import ac.mju.contractcheck.repository.PiiRuleRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실제 계약서 묶음(OCR 결과 JSON + 정답 CSV)으로 마스킹·조항 분할을 검증한다. 외부 API를 부르지 않는다.
 * 계약서에는 개인정보가 있으므로 저장소 밖(예: build/testdata)에 두고, 환경변수 {@code CONTRACT_CORPUS_DIR}가 있을 때만 돈다.
 * 디렉터리 구성: {@code 계약서_목록.csv}, {@code ocr/001.json ...}({@code {"pages": ["1쪽 텍스트", ...]}}).
 */
@EnabledIfEnvironmentVariable(named = "CONTRACT_CORPUS_DIR", matches = ".+")
class ContractCorpusMaskingTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern RESIDUAL_PII = Pattern.compile(
            "\\d{6}\\s*[-‐–—]\\s*\\d|(?<!\\d)01[016-9][-.\\s]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)|\\d{2,4}-\\d{2,6}-\\d{3,8}"
                    + "|0\\d{1,2}-\\d{3,4}-?\\s+-?\\d{4}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private final PiiMaskingService masking = new PiiMaskingService(
            new PiiRuleRepository(new DefaultResourceLoader(), "classpath:masking/pii-rules.yml"));
    private final ClauseSplitter splitter = new ClauseSplitter();

    @Test
    @DisplayName("실제 계약서 100건: 마스킹 뒤 개인정보가 남지 않고 조항이 나뉜다")
    void corpus() throws IOException {
        Path dir = Path.of(System.getenv("CONTRACT_CORPUS_DIR"));
        List<String[]> rows = readCsv(dir.resolve("계약서_목록.csv"));
        List<String> problems = new ArrayList<>();
        int checked = 0;
        for (String[] row : rows.subList(1, rows.size())) {
            Path ocr = dir.resolve("ocr").resolve(row[0] + ".json");
            if (!Files.exists(ocr)) {
                continue;
            }
            checked++;
            String text = ocrText(ocr);
            String masked;
            try {
                masked = masking.mask(text);
            } catch (MaskingException exception) {
                problems.add(row[0] + " 마스킹 실패 " + exception.getMessage());
                continue;
            }
            // 태깅 클라이언트가 받는 글, 곧 Gemini로 나가는 글을 가로채 검사한다.
            String sent = sentToTagging(masked);
            if (!sent.equals(masked)) {
                problems.add(row[0] + " 전송 글이 마스킹본과 다름");
            }
            Files.createDirectories(dir.resolve("masked"));
            Files.writeString(dir.resolve("masked").resolve(row[0] + ".txt"), sent, StandardCharsets.UTF_8);
            check(row, sent, problems);
        }
        Files.writeString(dir.resolve("report.txt"), String.join("\n", problems), StandardCharsets.UTF_8);
        assertThat(checked).as("검사한 계약서 수").isPositive();
        assertThat(problems).as("검사 %d건, 문제 목록은 report.txt", checked).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static String sentToTagging(String masked) {
        StringBuilder sent = new StringBuilder();
        ObjectProvider<TextTaggingClient> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn((chunk, attempt) -> {
            if (attempt == 1) {
                sent.append(chunk);
            }
            return chunk;
        });
        new OcrTextRefiner(provider).refine(masked);
        return sent.toString();
    }

    private void check(String[] row, String masked, List<String> problems) {
        String no = row[0];
        String joined = masked.replaceAll("[ \\t]", "");
        for (int index : new int[] {8, 9}) {
            String name = row[index].trim();
            if (!name.isEmpty() && joined.contains(name)) {
                problems.add(no + " 이름 남음 " + name);
            }
            // OCR이 성을 깨뜨려 읽어도(박→바) 이름 두 글자가 혼자 남으면 안 된다.
            if (name.length() == 3 && Pattern.compile("(?m)^.{0,2}" + name.substring(1) + ".{0,3}$").matcher(joined).find()) {
                problems.add(no + " 이름 일부 남음 " + name.substring(1));
            }
        }
        Matcher address = addressParts(row[4]);
        for (String token : address.tokens()) {
            if (masked.contains(token)) {
                problems.add(no + " 주소 남음 " + token);
            }
        }
        java.util.regex.Matcher residual = RESIDUAL_PII.matcher(masked);
        while (residual.find()) {
            problems.add(no + " 번호 남음 " + residual.group().replaceAll("\\d", "#"));
        }
        SplitClauses<ClauseDraft> split = splitter.split(masked);
        long articles = split.clauses().stream().filter(clause -> clause.title().startsWith("제")).count();
        if (articles < 9) {
            problems.add(no + " 제N조 조항 수 부족 " + articles);
        }
        if (split.paragraphFallback()) {
            problems.add(no + " 문단 대체 분할");
        }
        checkSpecialTerms(no, split.clauses(), problems);
    }

    /** 이 묶음은 특약이 4개다. 제9조 뒤에 특약 4개와 뒷부분(계좌·맺음말·서명란) 1개가 따로 있어야 한다. */
    private static void checkSpecialTerms(String no, List<ClauseDraft> clauses, List<String> problems) {
        int ninth = 0;
        while (ninth < clauses.size() && !clauses.get(ninth).title().replace(" ", "").startsWith("제9조")) {
            ninth++;
        }
        if (clauses.size() != ninth + 6) {
            problems.add(no + " 특약 분리 실패 제9조뒤=" + (clauses.size() - ninth - 1));
            return;
        }
        for (ClauseDraft clause : clauses.subList(ninth, ninth + 5)) {
            if (Pattern.compile("계좌번호|증명하기|주민등록번호").matcher(clause.text()).find()) {
                problems.add(no + " 특약에 뒷부분 섞임 no=" + clause.no());
            }
        }
    }

    /** 소재지에서 도로명+번호, 동·호 같이 단독으로 남으면 안 되는 조각을 뽑는다. */
    private static Matcher addressParts(String address) {
        List<String> tokens = new ArrayList<>();
        java.util.regex.Matcher road = Pattern.compile("([가-힣0-9]+(?:로|길))\\s*(\\d+(?:-\\d+)?)").matcher(address);
        if (road.find()) {
            tokens.add(road.group(1) + " " + road.group(2));
        }
        java.util.regex.Matcher unit = Pattern.compile("(\\d+동 \\d+호|\\d+호)").matcher(address);
        while (unit.find()) {
            tokens.add(unit.group(1));
        }
        return new Matcher(tokens);
    }

    private record Matcher(List<String> tokens) {}

    private static String ocrText(Path file) throws IOException {
        JsonNode pages = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8)).get("pages");
        List<String> texts = new ArrayList<>();
        pages.forEach(page -> texts.add(page.asString()));
        return String.join("\n", texts);
    }

    /** 따옴표 안의 쉼표를 처리하는 최소 CSV 읽기. */
    private static List<String[]> readCsv(Path file) throws IOException {
        List<String[]> rows = new ArrayList<>();
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            lines.filter(line -> !line.isBlank()).forEach(line -> rows.add(parse(line.replace("\uFEFF", ""))));
        }
        return rows;
    }

    private static String[] parse(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (char ch : line.toCharArray()) {
            if (ch == '"') {
                quoted = !quoted;
            } else if (ch == ',' && !quoted) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(ch);
            }
        }
        cells.add(cell.toString());
        return cells.toArray(new String[0]);
    }
}
