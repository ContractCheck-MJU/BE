package ac.mju.contractcheck.domain;

import java.time.LocalDate;

/**
 * 캘린더에 표시하는 한국 공휴일 및 주요 기념일.
 *
 * @param date 양력 날짜
 * @param name 공휴일·기념일 이름
 * @param holiday 법정공휴일·대체공휴일이면 true, 주요 기념일이면 false
 */
public record KoreanHoliday(LocalDate date, String name, boolean holiday) {}
