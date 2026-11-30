package ac.mju.contractcheck.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KoreanHolidayCalendarTest {

    @Test
    @DisplayName("2026년 5월은 노동절·어린이날·어버이날·스승의 날·부처님오신날과 대체공휴일이 날짜순으로 나온다")
    void may2026IncludesPublicHolidaysSubstitutesAndObservances() {
        List<KoreanHoliday> items = KoreanHolidayCalendar.of(2026, 5);

        assertThat(items).containsExactly(
                new KoreanHoliday(LocalDate.of(2026, 5, 1), "노동절", true),
                new KoreanHoliday(LocalDate.of(2026, 5, 5), "어린이날", true),
                new KoreanHoliday(LocalDate.of(2026, 5, 8), "어버이날", false),
                new KoreanHoliday(LocalDate.of(2026, 5, 15), "스승의 날", false),
                new KoreanHoliday(LocalDate.of(2026, 5, 24), "부처님오신날", true),
                new KoreanHoliday(LocalDate.of(2026, 5, 25), "대체공휴일(부처님오신날)", true));
    }

    @Test
    @DisplayName("2025년까지 근로자의 날과 제헌절은 대체공휴일이 없는 기념일이다")
    void laborAndConstitutionDayAreObservancesBefore2026() {
        assertThat(KoreanHolidayCalendar.of(2025, null))
                .contains(
                        new KoreanHoliday(LocalDate.of(2025, 5, 1), "근로자의 날", false),
                        new KoreanHoliday(LocalDate.of(2025, 7, 17), "제헌절", false))
                .extracting(KoreanHoliday::name)
                .doesNotContain("노동절");
    }

    @Test
    @DisplayName("2026년 제헌절은 공휴일이고 평일이라 대체공휴일이 없다")
    void constitutionDayIsPublicHolidayFrom2026() {
        assertThat(KoreanHolidayCalendar.of(2026, 7))
                .containsExactly(new KoreanHoliday(LocalDate.of(2026, 7, 17), "제헌절", true));
    }

    @Test
    @DisplayName("2027년 토요일과 겹치는 노동절·제헌절은 다음 월요일이 대체공휴일이다")
    void laborAndConstitutionDayGetSubstituteHolidays() {
        assertThat(KoreanHolidayCalendar.of(2027, 5))
                .contains(new KoreanHoliday(LocalDate.of(2027, 5, 3), "대체공휴일(노동절)", true));
        assertThat(KoreanHolidayCalendar.of(2027, 7))
                .containsExactly(
                        new KoreanHoliday(LocalDate.of(2027, 7, 17), "제헌절", true),
                        new KoreanHoliday(LocalDate.of(2027, 7, 19), "대체공휴일(제헌절)", true));
    }

    @Test
    @DisplayName("2026년 3월·8월·9월·10월 대체공휴일 규칙이 한국 공휴일법에 맞는다")
    void verifies2026SubstituteHolidayRules() {
        assertThat(KoreanHolidayCalendar.of(2026, 3))
                .extracting(KoreanHoliday::date)
                .containsExactly(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 2));
        assertThat(KoreanHolidayCalendar.of(2026, 8))
                .extracting(KoreanHoliday::date)
                .containsExactly(LocalDate.of(2026, 8, 15), LocalDate.of(2026, 8, 17));
        // 2026년 추석 연휴(9/24 목~9/26 토)는 토요일 단독 겹침이라 대체공휴일이 없다.
        assertThat(KoreanHolidayCalendar.of(2026, 9))
                .extracting(KoreanHoliday::date)
                .containsExactly(LocalDate.of(2026, 9, 24), LocalDate.of(2026, 9, 25), LocalDate.of(2026, 9, 26));
        assertThat(KoreanHolidayCalendar.of(2026, 10))
                .extracting(KoreanHoliday::date)
                .contains(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 9));
    }

    @Test
    @DisplayName("2025년 어린이날·부처님오신날 중복과 2028년 추석·개천절 중복은 대체공휴일을 1일씩만 만든다")
    void overlappingHolidaysCreateSingleSubstitute() {
        List<KoreanHoliday> may2025Substitutes = KoreanHolidayCalendar.of(2025, 5).stream()
                .filter(item -> item.name().startsWith("대체공휴일"))
                .toList();
        assertThat(may2025Substitutes)
                .extracting(KoreanHoliday::date)
                .containsExactly(LocalDate.of(2025, 5, 6));

        List<KoreanHoliday> oct2028Substitutes = KoreanHolidayCalendar.of(2028, 10).stream()
                .filter(item -> item.name().startsWith("대체공휴일"))
                .toList();
        assertThat(oct2028Substitutes)
                .extracting(KoreanHoliday::date)
                .containsExactly(LocalDate.of(2028, 10, 5));
    }
}
