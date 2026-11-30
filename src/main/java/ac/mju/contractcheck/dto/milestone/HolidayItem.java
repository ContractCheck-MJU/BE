package ac.mju.contractcheck.dto.milestone;

import ac.mju.contractcheck.domain.KoreanHoliday;

/** 캘린더 공휴일·주요 기념일 응답 항목. */
public record HolidayItem(String date, String name, boolean holiday) {

    public static HolidayItem from(KoreanHoliday item) {
        return new HolidayItem(item.date().toString(), item.name(), item.holiday());
    }
}
