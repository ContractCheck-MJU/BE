package ac.mju.contractcheck.domain;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gemini가 OCR 텍스트에 단 태그를 검증하고 반영한다. 모델이 글자를 지어내지(환각) 못하게, 모델은 글자를 쓰지 않고 태그만 단다.
 *
 * <ul>
 *   <li>{@code <del>…</del>}: 안의 내용을 지운다. 기호와 공백으로 된 OCR 잡음에만 쓴다.</li>
 *   <li>{@code <ws/>}: 그 자리에 띄어쓰기를 넣는다. 이미 공백이 있는 자리면 넣지 않는다.</li>
 * </ul>
 *
 * 태그를 모두 걷어낸 글이 원문과 한 글자도 다르면 응답 전체를 버린다(모델이 글자를 바꾸거나 더했다는 뜻). 글 앞뒤의
 * 공백·줄바꿈 차이는 보지 않고 원문의 것을 그대로 쓴다. 지운 글자가 너무 많아도 버린다. 버려진 경우 호출한 쪽이 원문을 그대로 쓴다.
 *
 * <p>뜻이 바뀔 수 있는 태그는 그 태그만 무시한다.
 * <ul>
 *   <li>삭제: 글자(한글·영문·한자)·숫자("①" 포함)·줄바꿈·대괄호(마스킹 토큰)가 들어 있는 삭제. "지지 않는다"의 "않"을 지울 수 없다.</li>
 *   <li>삭제: 숫자 옆의 기호("0.4"의 점, "40%"의 %), 두 숫자 사이의 공백.</li>
 *   <li>띄어쓰기: 숫자 표기 안("50,000", "1.5") 에 넣는 것.</li>
 * </ul>
 */
public final class TaggedTextEditor {

    /** 한 번에 지울 수 있는 글자 비율의 상한. 넘으면 모델이 내용을 지우려 한 것으로 본다. */
    static final double MAX_DELETE_RATIO = 0.3;

    private static final Pattern TAG = Pattern.compile("<del>|</del>|<ws\\s*/>");
    private static final Pattern ANY_TAG_LIKE = Pattern.compile("</?(?:del|ws)\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private TaggedTextEditor() {}

    /** 원문이 태그와 헷갈리는 글자를 이미 담고 있으면 모델에 맡길 수 없다. */
    public static boolean canTag(String original) {
        return original != null && !original.isBlank() && !ANY_TAG_LIKE.matcher(original).find();
    }

    /** 응답에 삭제·띄어쓰기 태그가 하나라도 있는지. */
    public static boolean hasTag(String tagged) {
        return tagged != null && TAG.matcher(tagged).find();
    }

    /**
     * 태그가 달린 응답을 검증해 반영한 글을 돌려준다.
     *
     * @return 반영한 글. 검증에 실패하면 비어 있다.
     */
    public static Optional<String> apply(String original, String tagged) {
        if (!canTag(original) || tagged == null) {
            return Optional.empty();
        }
        String source = normalize(original);
        String core = source.strip();
        String body = restoreReplacedSpaces(core, normalize(tagged).strip());
        // 태그를 걷어낸 글이 원문과 같은지 먼저 확인한다. 아래의 삭제 판정은 원문의 위치를 그대로 쓴다.
        if (!TAG.matcher(body).replaceAll("").strip().equals(core)) {
            return Optional.empty();
        }
        StringBuilder result = new StringBuilder();
        StringBuilder deletion = null; // <del> 안에 있는 동안만 null이 아니다.
        boolean pendingSpace = false;
        int position = 0; // core에서 다음에 읽을 위치
        int deleted = 0;
        int last = 0;
        Matcher matcher = TAG.matcher(body);
        while (matcher.find()) {
            String text = body.substring(last, matcher.start());
            position += text.length();
            if (deletion != null) {
                deletion.append(text);
            } else {
                pendingSpace = append(result, text, pendingSpace);
            }
            last = matcher.end();
            String tag = matcher.group();
            if ("<del>".equals(tag)) {
                if (deletion != null) {
                    return Optional.empty();
                }
                deletion = new StringBuilder();
            } else if ("</del>".equals(tag)) {
                if (deletion == null) {
                    return Optional.empty();
                }
                if (mayDelete(core, position - deletion.length(), position)) {
                    deleted += deletion.length();
                } else {
                    pendingSpace = append(result, deletion.toString(), pendingSpace);
                }
                deletion = null;
            } else if (deletion == null) {
                pendingSpace = true;
            }
        }
        if (deletion != null) {
            return Optional.empty();
        }
        append(result, body.substring(last), pendingSpace);
        if (ANY_TAG_LIKE.matcher(result).find() || deleted > core.length() * MAX_DELETE_RATIO) {
            return Optional.empty();
        }
        String leading = source.substring(0, source.length() - source.stripLeading().length());
        String trailing = source.substring(source.stripTrailing().length());
        return Optional.of(leading + result.toString().strip() + trailing);
    }

    /**
     * 모델이 원문의 공백 자리에 공백 대신 {@code <ws/>}만 적은 경우, 그 공백을 태그 앞에 되살린다. 줄바꿈은 되살리지 않는다.
     * 글자가 다르면 되살려도 원문과 맞지 않으므로 뒤의 대조에서 버려진다.
     */
    private static String restoreReplacedSpaces(String core, String body) {
        StringBuilder restored = new StringBuilder();
        int position = 0; // core에서 다음에 읽을 위치
        int last = 0;
        Matcher matcher = TAG.matcher(body);
        while (matcher.find()) {
            String text = body.substring(last, matcher.start());
            restored.append(text);
            position += text.length();
            if (matcher.group().startsWith("<ws")) {
                int expected = spacesAt(core, position);
                int written = spacesAt(TAG.matcher(body.substring(matcher.end())).replaceAll(""), 0);
                if (expected > written) {
                    restored.append(core, position, position + expected - written);
                    position += expected - written;
                }
            }
            restored.append(matcher.group());
            last = matcher.end();
        }
        return restored.append(body.substring(last)).toString();
    }

    /** {@code from}부터 이어지는 공백·탭의 수. */
    private static int spacesAt(String text, int from) {
        int index = from;
        while (index < text.length() && (text.charAt(index) == ' ' || text.charAt(index) == '\t')) {
            index++;
        }
        return Math.max(0, index - from);
    }

    /** {@code text}의 [from, to) 구간을 지워도 낱말·숫자·구조가 그대로인지. */
    private static boolean mayDelete(String text, int from, int to) {
        String target = text.substring(from, to);
        if (target.codePoints().anyMatch(TaggedTextEditor::isProtected)) {
            return false;
        }
        boolean digitBefore = isDigitAt(text, previousVisible(text, from));
        boolean digitAfter = isDigitAt(text, nextVisible(text, to));
        return target.isBlank() ? !(digitBefore && digitAfter) : !(digitBefore || digitAfter);
    }

    private static boolean isProtected(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint)
                || type == Character.LETTER_NUMBER
                || type == Character.OTHER_NUMBER
                || codePoint == '\n'
                || codePoint == '['
                || codePoint == ']';
    }

    private static int previousVisible(String text, int from) {
        int index = from - 1;
        while (index >= 0 && Character.isWhitespace(text.charAt(index))) {
            index--;
        }
        return index;
    }

    private static int nextVisible(String text, int from) {
        int index = from;
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    private static boolean isDigitAt(String text, int index) {
        return index >= 0 && index < text.length() && Character.isDigit(text.charAt(index));
    }

    /**
     * 글을 붙인다. 앞선 {@code <ws/>}가 있었고 앞뒤가 모두 공백이 아니면 공백 하나를 넣는다.
     *
     * @return 아직 반영하지 못한 {@code <ws/>}가 남았는지(글이 비어 있으면 다음으로 미룬다)
     */
    private static boolean append(StringBuilder result, String text, boolean pendingSpace) {
        if (text.isEmpty()) {
            return pendingSpace;
        }
        if (pendingSpace && !result.isEmpty() && !Character.isWhitespace(result.charAt(result.length() - 1))
                && !Character.isWhitespace(text.charAt(0))
                && !splitsNumber(result.charAt(result.length() - 1), text.charAt(0))) {
            result.append(' ');
        }
        result.append(text);
        return false;
    }

    /** 두 글자 사이에 공백을 넣으면 숫자 표기가 갈라지는지. */
    private static boolean splitsNumber(char before, char after) {
        return (Character.isDigit(before) || Character.isDigit(after))
                && isNumberPart(before) && isNumberPart(after);
    }

    private static boolean isNumberPart(char ch) {
        return Character.isDigit(ch) || ".,%-:/".indexOf(ch) >= 0;
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }
}
