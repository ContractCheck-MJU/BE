package ac.mju.contractcheck.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 한국의 법정공휴일(양력·음력·대체공휴일)과 주요 기념일을 연·월 단위로 계산한다.
 * 임대차 잔금·전입신고·확정일자 등 관공서·은행 영업일을 확인할 때 참고하는 달력 표시용 데이터다.
 */
public final class KoreanHolidayCalendar {

    private record LunarHolidays(LocalDate seollal, LocalDate buddhaBirthday, LocalDate chuseok) {}

    /** 한국천문연구원 월력요항 기준 2024~2028년 음력 공휴일 당일(양력 환산). */
    private static final Map<Integer, LunarHolidays> LUNAR_BY_YEAR = Map.of(
            2024, new LunarHolidays(LocalDate.of(2024, 2, 10), LocalDate.of(2024, 5, 15), LocalDate.of(2024, 9, 17)),
            2025, new LunarHolidays(LocalDate.of(2025, 1, 29), LocalDate.of(2025, 5, 5), LocalDate.of(2025, 10, 6)),
            2026, new LunarHolidays(LocalDate.of(2026, 2, 17), LocalDate.of(2026, 5, 24), LocalDate.of(2026, 9, 25)),
            2027, new LunarHolidays(LocalDate.of(2027, 2, 7), LocalDate.of(2027, 5, 13), LocalDate.of(2027, 9, 15)),
            2028, new LunarHolidays(LocalDate.of(2028, 1, 27), LocalDate.of(2028, 5, 2), LocalDate.of(2028, 10, 3)));

    /** 노동절(5/1)과 제헌절(7/17)이 관공서 공휴일이 된 첫 해(대통령령 제36290호). 그 전에는 기념일이다. */
    private static final int LABOR_AND_CONSTITUTION_DAY_HOLIDAY_FROM = 2026;

    private KoreanHolidayCalendar() {}

    /** 지정한 연도(월이 있으면 해당 월만)의 공휴일·기념일을 날짜 오름차순으로 돌려준다. */
    public static List<KoreanHoliday> of(int year, Integer month) {
        List<KoreanHoliday> publicHolidays = new ArrayList<>();
        Map<LocalDate, Integer> holidayCounts = new HashMap<>();

        // 고정 양력 법정공휴일
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 1, 1), "신정");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 3, 1), "삼일절");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 5, 5), "어린이날");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 6, 6), "현충일");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 8, 15), "광복절");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 10, 3), "개천절");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 10, 9), "한글날");
        addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 12, 25), "성탄절");
        boolean laborAndConstitutionDayOff = year >= LABOR_AND_CONSTITUTION_DAY_HOLIDAY_FROM;
        if (laborAndConstitutionDayOff) {
            addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 5, 1), "노동절");
            addPublic(publicHolidays, holidayCounts, LocalDate.of(year, 7, 17), "제헌절");
        }

        // 음력 법정공휴일 (설날 연휴·부처님오신날·추석 연휴)
        LunarHolidays lunar = LUNAR_BY_YEAR.get(year);
        if (lunar != null) {
            addPublic(publicHolidays, holidayCounts, lunar.seollal().minusDays(1), "설날 연휴");
            addPublic(publicHolidays, holidayCounts, lunar.seollal(), "설날");
            addPublic(publicHolidays, holidayCounts, lunar.seollal().plusDays(1), "설날 연휴");
            addPublic(publicHolidays, holidayCounts, lunar.buddhaBirthday(), "부처님오신날");
            addPublic(publicHolidays, holidayCounts, lunar.chuseok().minusDays(1), "추석 연휴");
            addPublic(publicHolidays, holidayCounts, lunar.chuseok(), "추석");
            addPublic(publicHolidays, holidayCounts, lunar.chuseok().plusDays(1), "추석 연휴");
        }

        // 공휴일에 관한 법률 기준 대체공휴일 계산
        Set<LocalDate> occupied = new HashSet<>(holidayCounts.keySet());
        Set<LocalDate> substitutedDates = new HashSet<>();
        List<KoreanHoliday> substitutes = new ArrayList<>();

        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 3, 1), "삼일절");
        if (laborAndConstitutionDayOff) {
            addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 5, 1), "노동절");
            addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 7, 17), "제헌절");
        }
        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 5, 5), "어린이날");
        if (lunar != null) {
            addLunarGroupSubstitute(substitutes, occupied, substitutedDates, holidayCounts, lunar.seollal(), "설날");
            addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, lunar.buddhaBirthday(), "부처님오신날");
            addLunarGroupSubstitute(substitutes, occupied, substitutedDates, holidayCounts, lunar.chuseok(), "추석");
        }
        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 8, 15), "광복절");
        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 10, 3), "개천절");
        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 10, 9), "한글날");
        addSingleSubstitute(substitutes, occupied, substitutedDates, holidayCounts, LocalDate.of(year, 12, 25), "성탄절");

        // 법정 공휴일은 아니지만 달력에서 참고하는 주요 기념일
        List<KoreanHoliday> observances = new ArrayList<>(List.of(
                new KoreanHoliday(LocalDate.of(year, 4, 5), "식목일", false),
                new KoreanHoliday(LocalDate.of(year, 5, 8), "어버이날", false),
                new KoreanHoliday(LocalDate.of(year, 5, 15), "스승의 날", false),
                new KoreanHoliday(LocalDate.of(year, 10, 1), "국군의 날", false)));
        if (!laborAndConstitutionDayOff) {
            observances.add(new KoreanHoliday(LocalDate.of(year, 5, 1), "근로자의 날", false));
            observances.add(new KoreanHoliday(LocalDate.of(year, 7, 17), "제헌절", false));
        }

        List<KoreanHoliday> all = new ArrayList<>(publicHolidays.size() + substitutes.size() + observances.size());
        all.addAll(publicHolidays);
        all.addAll(substitutes);
        all.addAll(observances);
        all.sort(Comparator.comparing(KoreanHoliday::date)
                .thenComparing(KoreanHoliday::holiday, Comparator.reverseOrder())
                .thenComparing(KoreanHoliday::name));

        return all.stream()
                .filter(item -> item.date().getYear() == year)
                .filter(item -> month == null || item.date().getMonthValue() == month)
                .toList();
    }

    private static void addPublic(List<KoreanHoliday> target, Map<LocalDate, Integer> counts, LocalDate date, String name) {
        target.add(new KoreanHoliday(date, name, true));
        counts.merge(date, 1, Integer::sum);
    }

    /** 단일 공휴일(삼일절·노동절·어린이날·부처님오신날·제헌절·광복절·개천절·한글날·성탄절):토·일 또는 다른 공휴일과 겹치면 대체공휴일 부여. */
    private static void addSingleSubstitute(
            List<KoreanHoliday> substitutes,
            Set<LocalDate> occupied,
            Set<LocalDate> substitutedDates,
            Map<LocalDate, Integer> counts,
            LocalDate date,
            String name) {
        if (substitutedDates.contains(date)) {
            return;
        }
        boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
        boolean overlaps = counts.getOrDefault(date, 0) > 1;
        if (!weekend && !overlaps) {
            return;
        }
        LocalDate sub = nextWeekdayNotOccupied(date.plusDays(1), occupied);
        occupied.add(sub);
        substitutedDates.add(date);
        substitutes.add(new KoreanHoliday(sub, "대체공휴일(" + name + ")", true));
    }

    /** 설날·추석 3일 연휴: 일요일 또는 다른 공휴일과 겹치면 연휴 뒤 첫 비공휴일 평일이 대체공휴일이다(토요일 단독은 제외). */
    private static void addLunarGroupSubstitute(
            List<KoreanHoliday> substitutes,
            Set<LocalDate> occupied,
            Set<LocalDate> substitutedDates,
            Map<LocalDate, Integer> counts,
            LocalDate center,
            String name) {
        List<LocalDate> days = List.of(center.minusDays(1), center, center.plusDays(1));
        List<LocalDate> triggers = days.stream()
                .filter(day -> !substitutedDates.contains(day))
                .filter(day -> day.getDayOfWeek() == DayOfWeek.SUNDAY || counts.getOrDefault(day, 0) > 1)
                .toList();
        if (triggers.isEmpty()) {
            return;
        }
        LocalDate sub = nextWeekdayNotOccupied(center.plusDays(2), occupied);
        occupied.add(sub);
        substitutedDates.addAll(triggers);
        substitutes.add(new KoreanHoliday(sub, "대체공휴일(" + name + ")", true));
    }

    private static LocalDate nextWeekdayNotOccupied(LocalDate start, Set<LocalDate> occupied) {
        LocalDate candidate = start;
        while (candidate.getDayOfWeek() == DayOfWeek.SATURDAY
                || candidate.getDayOfWeek() == DayOfWeek.SUNDAY
                || occupied.contains(candidate)) {
            candidate = candidate.plusDays(1);
        }
        return candidate;
    }
}
