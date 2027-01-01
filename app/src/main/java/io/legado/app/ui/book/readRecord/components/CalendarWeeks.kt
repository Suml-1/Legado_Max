package io.legado.app.ui.book.readRecord.components

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** 月历只包含与当月相交的完整周，月末恰好是周日时不再补一周。 */
internal fun calendarWeeks(month: YearMonth): List<List<LocalDate>> {
    val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    return generateSequence(first) { it.plusDays(1) }
        .takeWhile { it <= last }
        .chunked(7)
        .toList()
}
