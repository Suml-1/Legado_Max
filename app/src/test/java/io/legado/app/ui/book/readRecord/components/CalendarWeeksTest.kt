package io.legado.app.ui.book.readRecord.components

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class CalendarWeeksTest {
    @Test
    fun `周日结束的平年二月恰好四行`() = runTest {
        val weeks = calendarWeeks(YearMonth.of(2021, 2))
        assertEquals(4, weeks.size)
        assertEquals(LocalDate.of(2021, 2, 28), weeks.last().last())
    }

    @Test
    fun `跨年和闰月补到当周周日且不多出空周`() = runTest {
        val december = calendarWeeks(YearMonth.of(2026, 12))
        assertEquals(LocalDate.of(2026, 11, 30), december.first().first())
        assertEquals(LocalDate.of(2027, 1, 3), december.last().last())
        assertEquals(LocalDate.of(2024, 2, 29), calendarWeeks(YearMonth.of(2024, 2)).last()[3])
        for (i in 0L until 4_800L) {
            val month = YearMonth.of(2000, 1).plusMonths(i)
            val weeks = calendarWeeks(month)
            assertTrue(weeks.all { it.size == 7 && it.first().dayOfWeek == DayOfWeek.MONDAY && it.last().dayOfWeek == DayOfWeek.SUNDAY })
            assertTrue(weeks.all { week -> week.any { YearMonth.from(it) == month } })
            assertEquals((1..month.lengthOfMonth()).map(month::atDay), weeks.flatten().filter { YearMonth.from(it) == month })
        }
    }
}
