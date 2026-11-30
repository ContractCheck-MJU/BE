package ac.mju.contractcheck.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.NonNull;

/**
 * 개인정보 마스킹 규칙 한 건(FR-UPL-04). 정규식과 치환 문자를 가진다. 규칙 내용은 파일에서 오고 이 클래스는 파일 형식을 모른다.
 * id·치환 문자가 비었거나 치환 문자가 없는 캡처 그룹을 참조하면 만들어지지 않는다(정합성).
 *
 * @param id 규칙 이름. 로그에 건수와 함께 남기며 원문은 남기지 않는다.
 * @param description 무엇을 가리는 규칙인지
 * @param pattern 가릴 값을 찾는 정규식
 * @param replacement 치환 문자. {@code $1}처럼 캡처 그룹을 참조할 수 있다.
 * @param verify true면 마스킹 뒤에도 이 패턴이 남아 있는지 검사해, 남아 있으면 외부 전송을 막는다.
 * @param after 있으면 이 패턴이 처음 나온 자리의 뒤쪽에만 규칙을 적용한다(서명란처럼 문서의 한 구간). 나오지 않으면 아무것도 바꾸지 않는다.
 *     없으면 null이고 텍스트 전체에 적용한다.
 */
public record PiiRule(
        String id, String description, @NonNull Pattern pattern, String replacement, boolean verify, Pattern after) {

    private static final Pattern GROUP_REFERENCE = Pattern.compile("(?<!\\\\)\\$(\\d+)");

    /** 텍스트 전체에 적용하는 규칙. */
    public PiiRule(String id, String description, Pattern pattern, String replacement, boolean verify) {
        this(id, description, pattern, replacement, verify, null);
    }

    public PiiRule {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("마스킹 규칙 id가 비어 있습니다.");
        }
        if (replacement == null || replacement.isEmpty()) {
            throw new IllegalArgumentException("마스킹 규칙 '" + id + "'의 치환 문자가 비어 있습니다.");
        }
        description = description == null ? "" : description;
        int groups = pattern.matcher("").groupCount();
        Matcher reference = GROUP_REFERENCE.matcher(replacement);
        while (reference.find()) {
            if (Integer.parseInt(reference.group(1)) > groups) {
                throw new IllegalArgumentException(
                        "마스킹 규칙 '" + id + "'의 치환 문자가 없는 그룹 $" + reference.group(1) + "을 참조합니다. 그룹 수=" + groups);
            }
        }
    }

    /** 패턴에 맞는 모든 부분을 치환 문자로 바꾼 텍스트. */
    public String apply(@NonNull String text) {
        int start = scopeStart(text);
        return text.substring(0, start) + pattern.matcher(text.substring(start)).replaceAll(replacement);
    }

    /** 패턴에 맞는 부분의 개수. 마스킹 건수 로그에 쓴다. */
    public int count(@NonNull String text) {
        return (int) pattern.matcher(text.substring(scopeStart(text))).results().count();
    }

    public boolean matches(@NonNull String text) {
        return pattern.matcher(text.substring(scopeStart(text))).find();
    }

    /** 규칙을 적용할 구간의 시작 위치. {@code after}가 텍스트에 없으면 끝 위치(적용할 구간 없음)다. */
    private int scopeStart(String text) {
        if (after == null) {
            return 0;
        }
        Matcher matcher = after.matcher(text);
        return matcher.find() ? matcher.end() : text.length();
    }
}
