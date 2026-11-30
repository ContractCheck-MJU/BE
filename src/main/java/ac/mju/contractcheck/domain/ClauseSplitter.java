package ac.mju.contractcheck.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OCR 원문을 조항으로 나눈다(FR-UPL-03, TC-UPL-010~012).
 *
 * <ul>
 *   <li>"제N조", "제 N 조", "제N조의M"은 조항의 시작이다. 줄 시작이면 "(제목)"이 붙거나 뒤가 공백·줄 끝일 때,
 *       줄 중간이면 "(제목)"이 붙고 그 뒤가 공백·줄 끝일 때만 시작으로 본다.
 *       본문 중 "제3조에 따라", "제3조(수리)에 따라" 같은 참조는 분할하지 않는다.</li>
 *   <li>특약사항 구간("[특약사항]", 단독 줄 "특약사항", 줄 시작 "특약사항 1.")에서는 1부터 이어지는 "N." / "N)" 번호마다
 *       개별 조항이다. 한 줄에 이어 써도 나눈다. 구간 뒤의 계좌 안내는 "계좌번호" 조항이다.</li>
 *   <li>첫 제N조 앞의 "1. 부동산의 표시"는 "부동산의 표시" 조항으로 나눈다. "2. 계약내용" 표제만 있는 구간은 남기지 않는다.</li>
 *   <li>마지막 조·특약 뒤의 맺음말("본 계약을 증명…보관한다"와 계약 일자)은 "맺음말", 그 뒤는 "서명란" 조항이다.</li>
 *   <li>제N조가 하나도 없고 특약사항 표시도 없으면 줄 시작의 "N." / "N)" 번호마다 조항이다.
 *       제N조가 있는 문서의 하위 번호는 그 조항 안에 남긴다.</li>
 *   <li>어떤 패턴도 없으면 빈 줄 기준 문단으로 대체 분할하고 {@link SplitClauses#paragraphFallback()}을 true로 둔다.</li>
 * </ul>
 *
 * 조항의 text는 제목을 포함한 원문 구간이다. 첫 조항 앞의 문구(문서 제목, 당사자 표시)는 제목 없는 첫 조항으로 남긴다.
 * 계약서 처리는 {@link #body}로 첫 조부터 특약까지만 남긴 글을 나눈다.
 *
 * 스펙 미정: 번호 조항·문단 조항의 title(지금은 빈 문자열), 머리말·계좌번호·맺음말·서명란 구간의 처리 방식과 title(임시 이름).
 */
public class ClauseSplitter {

    private static final Pattern ARTICLE = Pattern.compile("(?<![\\p{L}\\d])제\\s*\\d+\\s*조(?:\\s*의\\s*\\d+)?");
    private static final Pattern TITLE_PAREN = Pattern.compile("^\\s*\\([^()\\n]{1,100}\\)");
    /**
     * 특약 표시: "[특약사항]", 단독 줄의 "특약사항", 줄 시작의 "특약사항 1."(OCR이 표시와 1번을 한 줄로 읽은 경우).
     * "특약사항에 따른다", "특약사항 제1호" 같은 본문 참조는 맞지 않는다. 공백 반복은 서로 붙지 않게 써서 역추적을 막는다.
     */
    private static final Pattern SPECIAL_MARK = Pattern.compile(
            "\\[\\s*+특약\\s*+사항\\s*+\\]"
                    + "|(?m)^[ \\t]*+특약[ \\t]?사항[ \\t]*+(?:[:：][ \\t]*+)?(?:$|(?=1[.)][ \\t]))");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}\\d.,])(\\d{1,2})\\s*+[.)]\\s++(?=\\S)");
    /** OCR이 특약 번호를 글자로 잘못 읽은 줄 시작(예: "2."를 "결."로). */
    private static final Pattern GARBLED_NUMBER = Pattern.compile("(?m)^[ \\t]*+(\\p{L}[.)])[ \\t]");
    /**
     * 특약 뒤에 오는 계좌 안내("계좌번호:"), 맺음말, 일자만 적힌 줄. 마스킹 후 "[계좌번호]"로 시작하는 줄도 포함한다.
     * 특약 본문이 줄바꿈되어 날짜나 "계좌"로 시작하는 것은 자르지 않는다.
     */
    private static final Pattern SPECIAL_TAIL = Pattern.compile(
            "(?m)^[ \\t]*+(?:\\[계좌번호\\]|(?:입금[ \\t]?)?계좌[ \\t]?번호[ \\t]*+[:：]|본[ \\t]?계약을[ \\t]?증명"
                    + "|\\d{4}[ \\t]?년[ \\t]?\\d{1,2}[ \\t]?월(?:[ \\t]?\\d{1,2}[ \\t]?일?)?[ \\t]*+$)");
    /** 첫 제N조 앞의 표제. 조항 안에서 가리키는 말은 나누지 않도록 첫 조 앞에서만 찾는다. */
    private static final Pattern PROPERTY_HEADING =
            Pattern.compile("(?<![\\p{L}\\d.])1\\s*+\\.\\s*+부\\s?동\\s?산\\s?의\\s*+표\\s?시");
    private static final Pattern CONTENT_HEADING =
            Pattern.compile("(?<![\\p{L}\\d.])2\\s*+\\.\\s*+계\\s?약\\s?내\\s?용(?!\\p{L})");
    /** 줄 시작의 맺음말. */
    private static final Pattern CLOSING = Pattern.compile("(?m)^[ \\t]*+본\\s?계\\s?약\\s?을\\s?증\\s?명");
    /** 맺음말의 끝("보관한다.")과 바로 뒤의 계약 일자 줄. OCR이 일자의 월·일을 깨뜨려도 "년" 뒤 짧은 줄이면 일자로 본다. */
    private static final Pattern CLOSING_END = Pattern.compile(
            "보\\s*+관\\s*+한\\s*+다(?:[ \\t]*+\\.)?(?:\\s*+\\d{4}\\s?년[^\\n]{0,14}(?=\\n|$))?");
    /** 맺음말 시작에서 끝을 찾는 범위(글자 수). */
    private static final int CLOSING_LIMIT = 250;
    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n");
    /** "2026년 07월 20일"(OCR이 "일"을 빠뜨린 것 포함)과 "2026-07-20"·"2026.7.20" 형태의 날짜. */
    private static final Pattern DATE = Pattern.compile("(?<!\\d)(?:\\d{4}\\s?년\\s?\\d{1,2}\\s?월\\s?\\d{1,2}(?:\\s?일)?"
            + "|\\d{4}[.\\-/]\\s?\\d{1,2}[.\\-/]\\s?\\d{1,2})(?!\\d)");

    public SplitClauses<ClauseDraft> split(String rawText) {
        String text = normalize(rawText);
        if (text.isEmpty()) {
            return new SplitClauses<>(List.of(), false);
        }
        List<Mark> marks = findMarks(text);
        if (marks.isEmpty()) {
            return new SplitClauses<>(paragraphs(text), true);
        }
        return new SplitClauses<>(clausesFrom(text, marks), false);
    }

    /**
     * 분석에 쓰는 본문: 첫 제N조부터 특약 끝까지. 그 앞의 머리말·부동산의 표시와 뒤의 계좌번호·맺음말·서명란은 뺀다.
     * 제N조가 없는 문서는 경계를 알 수 없으므로 자르지 않는다.
     */
    public String body(String rawText) {
        String text = normalize(rawText);
        List<Mark> marks = findMarks(text);
        int start = marks.stream().filter(mark -> mark.kind() == Kind.ARTICLE).mapToInt(Mark::start).findFirst().orElse(-1);
        if (start < 0) {
            return text;
        }
        int end = marks.stream()
                .filter(mark -> mark.kind() == Kind.TAIL && mark.start() > start)
                .mapToInt(Mark::start)
                .findFirst()
                .orElse(text.length());
        return text.substring(start, end).strip();
    }

    /**
     * 화면에 보내는 글: {@link #body 본문}과, 본문 밖 구간(머리말·맺음말·서명란 등)에 적힌 날짜. 일정 추출에 쓸 날짜 말고는
     * 본문 밖의 글자를 내보내지 않는다.
     */
    public String sharedText(String fullText) {
        String text = normalize(fullText);
        String body = body(text);
        if (body.equals(text)) {
            return text;
        }
        int start = text.indexOf(body);
        String outside = text.substring(0, start) + "\n" + text.substring(start + body.length());
        StringBuilder shared = new StringBuilder(body);
        Matcher date = DATE.matcher(outside);
        while (date.find()) {
            shared.append('\n').append(date.group());
        }
        return shared.toString();
    }

    private static String normalize(String rawText) {
        if (rawText == null) {
            return "";
        }
        return rawText.replace("\r\n", "\n").replace('\r', '\n').strip();
    }

    private List<Mark> findMarks(String text) {
        List<Mark> articles = articleMarks(text);
        List<Mark> specials = specialMarks(text);
        List<Mark> marks = new ArrayList<>(articles);
        marks.addAll(specials);
        marks.addAll(numberMarks(text, articles, specials));
        if (!articles.isEmpty()) {
            marks.addAll(headMarks(text, articles.get(0).start()));
        }
        int lastHeading = marks.stream().filter(mark -> mark.kind() != Kind.NUMBER).mapToInt(Mark::start).max().orElse(-1);
        if (lastHeading >= 0) {
            marks.addAll(closingMarks(text, lastHeading));
        }
        marks.sort(Comparator.comparingInt(Mark::start));
        return marks;
    }

    /** 첫 조 앞의 "부동산의 표시"와 "계약내용" 표제. */
    private static List<Mark> headMarks(String text, int firstArticle) {
        List<Mark> marks = new ArrayList<>();
        Matcher property = PROPERTY_HEADING.matcher(text).region(0, firstArticle);
        if (property.find()) {
            marks.add(new Mark(property.start(), Kind.SECTION, "부동산의 표시"));
        }
        Matcher content = CONTENT_HEADING.matcher(text).region(0, firstArticle);
        if (content.find()) {
            marks.add(new Mark(content.start(), Kind.HEADER, "계약내용"));
        }
        return marks;
    }

    /** {@code from} 뒤의 맺음말과, 맺음말이 끝난 뒤 남는 서명란. */
    private static List<Mark> closingMarks(String text, int from) {
        Matcher closing = CLOSING.matcher(text).region(from, text.length());
        closing.useAnchoringBounds(false);
        if (!closing.find()) {
            return List.of();
        }
        List<Mark> marks = new ArrayList<>();
        marks.add(new Mark(closing.start(), Kind.TAIL, "맺음말"));
        Matcher end = CLOSING_END.matcher(text)
                .region(closing.end(), Math.min(text.length(), closing.end() + CLOSING_LIMIT));
        end.useTransparentBounds(true);
        end.useAnchoringBounds(false);
        if (end.find()) {
            int signature = end.end();
            while (signature < text.length() && Character.isWhitespace(text.charAt(signature))) {
                signature++;
            }
            if (signature < text.length()) {
                marks.add(new Mark(signature, Kind.TAIL, "서명란"));
            }
        }
        return marks;
    }

    private List<Mark> articleMarks(String text) {
        List<Mark> marks = new ArrayList<>();
        Matcher matcher = ARTICLE.matcher(text);
        while (matcher.find()) {
            int end = matcher.end();
            Matcher paren = TITLE_PAREN.matcher(text.substring(end));
            boolean hasTitle = paren.find();
            int titleEnd = hasTitle ? end + paren.end() : end;
            boolean atLineStart = startsLine(text, matcher.start());
            boolean heading = atLineStart
                    ? (hasTitle || endsHeadingWord(text, end))
                    : (hasTitle && endsHeadingWord(text, titleEnd));
            if (!heading) {
                continue;
            }
            String title = text.substring(matcher.start(), titleEnd).replaceAll("\\s+", " ").strip();
            marks.add(new Mark(matcher.start(), Kind.ARTICLE, title));
        }
        return marks;
    }

    private List<Mark> specialMarks(String text) {
        List<Mark> marks = new ArrayList<>();
        Matcher matcher = SPECIAL_MARK.matcher(text);
        while (matcher.find()) {
            marks.add(new Mark(matcher.start(), Kind.SPECIAL, "특약사항"));
        }
        return marks;
    }

    private List<Mark> numberMarks(String text, List<Mark> articles, List<Mark> specials) {
        List<Mark> marks = new ArrayList<>();
        if (articles.isEmpty() && specials.isEmpty()) {
            Matcher matcher = NUMBER.matcher(text);
            while (matcher.find()) {
                if (startsLine(text, matcher.start())) {
                    marks.add(new Mark(matcher.start(), Kind.NUMBER, ""));
                }
            }
            return marks;
        }
        for (Mark special : specials) {
            int articleStart = nextArticleStart(articles, special.start(), text.length());
            int tailStart = specialTailStart(text, special.start(), articleStart);
            marks.addAll(specialNumberMarks(text, special.start(), tailStart));
            // 맺음말은 closingMarks가 나눈다. 여기서는 그 앞의 계좌 안내(또는 일자 줄)만 표시한다.
            if (tailStart < articleStart && !startsAt(CLOSING, text, tailStart)) {
                String line = text.substring(tailStart, Math.min(text.length(), tailStart + 20));
                marks.add(new Mark(tailStart, Kind.TAIL, line.contains("계좌") ? "계좌번호" : ""));
            }
        }
        return marks;
    }

    /**
     * 특약 구간에서 1부터 이어지는 번호의 위치. OCR이 번호를 글자로 잘못 읽은 줄("결."처럼 줄 시작의 한 글자 + 점)은
     * 바로 다음 번호가 하나 건너뛴 번호일 때만 빠진 번호로 본다.
     */
    private static List<Mark> specialNumberMarks(String text, int from, int to) {
        List<int[]> candidates = new ArrayList<>();
        Matcher number = NUMBER.matcher(text).region(from, to);
        while (number.find()) {
            candidates.add(new int[] {number.start(), Integer.parseInt(number.group(1))});
        }
        Matcher garbled = GARBLED_NUMBER.matcher(text).region(from, to);
        garbled.useAnchoringBounds(false);
        while (garbled.find()) {
            candidates.add(new int[] {garbled.start(1), 0});
        }
        candidates.sort(Comparator.comparingInt(candidate -> candidate[0]));

        List<Mark> marks = new ArrayList<>();
        int expected = 1;
        for (int i = 0; i < candidates.size(); i++) {
            int value = candidates.get(i)[1];
            boolean accepted = value == expected
                    || (value == 0 && expected > 1 && nextNumber(candidates, i) == expected + 1);
            if (accepted) {
                marks.add(new Mark(candidates.get(i)[0], Kind.NUMBER, ""));
                expected++;
            }
        }
        return marks;
    }

    private static int nextNumber(List<int[]> candidates, int index) {
        for (int i = index + 1; i < candidates.size(); i++) {
            if (candidates.get(i)[1] > 0) {
                return candidates.get(i)[1];
            }
        }
        return -1;
    }

    /** 특약 구간 뒤의 계좌 안내·맺음말·일자 줄이 시작하는 위치. 없으면 {@code zoneEnd}. */
    private static int specialTailStart(String text, int from, int zoneEnd) {
        Matcher matcher = SPECIAL_TAIL.matcher(text).region(from, zoneEnd);
        matcher.useAnchoringBounds(false);
        return matcher.find() ? matcher.start() : zoneEnd;
    }

    private static boolean startsAt(Pattern pattern, String text, int index) {
        Matcher matcher = pattern.matcher(text).region(index, text.length());
        matcher.useAnchoringBounds(false);
        return matcher.lookingAt();
    }

    private static int nextArticleStart(List<Mark> articles, int from, int fallback) {
        return articles.stream().mapToInt(Mark::start).filter(start -> start > from).min().orElse(fallback);
    }

    private static boolean startsLine(String text, int index) {
        for (int i = index - 1; i >= 0; i--) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                return true;
            }
            if (!Character.isWhitespace(ch)) {
                return false;
            }
        }
        return true;
    }

    private static boolean endsHeadingWord(String text, int end) {
        return end >= text.length() || Character.isWhitespace(text.charAt(end));
    }

    private List<ClauseDraft> clausesFrom(String text, List<Mark> marks) {
        List<ClauseDraft> clauses = new ArrayList<>();
        String preamble = text.substring(0, marks.get(0).start()).strip();
        if (!preamble.isEmpty()) {
            clauses.add(new ClauseDraft(clauses.size() + 1, "", preamble));
        }
        for (int i = 0; i < marks.size(); i++) {
            Mark mark = marks.get(i);
            int end = (i + 1 < marks.size()) ? marks.get(i + 1).start() : text.length();
            String segment = text.substring(mark.start(), end).strip();
            if (mark.kind() == Kind.SPECIAL && isOnlyHeader(segment)
                    || mark.kind() == Kind.HEADER && CONTENT_HEADING.matcher(segment).replaceAll("").isBlank()) {
                continue;
            }
            clauses.add(new ClauseDraft(clauses.size() + 1, mark.title(), segment));
        }
        return clauses;
    }

    private static boolean isOnlyHeader(String segment) {
        return SPECIAL_MARK.matcher(segment).replaceAll("").isBlank();
    }

    private List<ClauseDraft> paragraphs(String text) {
        List<ClauseDraft> clauses = new ArrayList<>();
        for (String paragraph : BLANK_LINES.split(text)) {
            String stripped = paragraph.strip();
            if (!stripped.isEmpty()) {
                clauses.add(new ClauseDraft(clauses.size() + 1, "", stripped));
            }
        }
        return clauses;
    }

    private enum Kind {
        ARTICLE,
        SPECIAL,
        NUMBER,
        SECTION,
        HEADER,
        TAIL
    }

    private record Mark(int start, Kind kind, String title) {}
}
