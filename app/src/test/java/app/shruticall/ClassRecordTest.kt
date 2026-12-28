package app.shruticall

import app.shruticall.data.ClassRecord
import app.shruticall.data.ClassTimes
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.Student
import app.shruticall.data.exactText
import app.shruticall.data.roundedText
import app.shruticall.data.totalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class ClassRecordTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private val times = ClassTimes(india, clock24 = false)

    private fun record(day: Int, month: Int, hour: Int, minute: Int, minutes: Int, name: String = "Rohan", note: String = ""): ClassRecord {
        val start = ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, india).toInstant().toEpochMilli()
        return ClassRecord(start, "k", Role.TEACHER, name, start, start + minutes * 60_000L, Shruti(0, false), Shruti(7, true), note)
    }

    @Test
    fun `lists round to half hours`() {
        val minutes = mapOf(
            0 to "Under 15 min", 14 to "Under 15 min", 15 to "30 min", 30 to "30 min", 44 to "30 min",
            45 to "1 hr", 56 to "1 hr", 74 to "1 hr", 75 to "1 hr 30 min", 90 to "1 hr 30 min", 118 to "2 hr",
        )
        minutes.forEach { (length, text) -> assertEquals("$length min", text, roundedText(length * 60_000L)) }
    }

    @Test
    fun `details are exact`() {
        assertEquals("0 sec", exactText(0))
        assertEquals("48 sec", exactText(48_900))
        assertEquals("55 min 48 sec", exactText((55 * 60 + 48) * 1000L))
        assertEquals("1 hr", exactText(3_600_000))
        assertEquals("1 hr 2 min 5 sec", exactText(3_725_000))
    }

    @Test
    fun `totals add up what the list shows`() {
        assertEquals("3 classes, 2 hr", totalText(listOf(record(1, 12, 17, 0, 56), record(2, 12, 17, 0, 31), record(3, 12, 17, 0, 25))))
        assertEquals("2 classes, 1 hr", totalText(listOf(record(1, 12, 17, 0, 56), record(2, 12, 17, 0, 3))))
        assertEquals("1 class", totalText(listOf(record(1, 12, 17, 0, 3))))
    }

    @Test
    fun `a clock set back never gives a negative length`() {
        val odd = record(1, 12, 17, 0, 10).let { it.copy(endedAt = it.startedAt - 5_000) }
        assertEquals(0, odd.length)
    }

    @Test
    fun `months follow the phone's own time zone`() {
        // Half past midnight on 1 December in India is still 30 November in London.
        val late = record(1, 12, 0, 30, 45)
        assertEquals(YearMonth.of(2026, 12), times.byMonth(listOf(late)).single().first)
        assertEquals(YearMonth.of(2026, 11), ClassTimes(ZoneId.of("Europe/London"), false).byMonth(listOf(late)).single().first)
    }

    @Test
    fun `newest month and class come first`() {
        val months = times.byMonth(listOf(record(3, 11, 17, 0, 60), record(1, 12, 17, 0, 60), record(8, 12, 17, 0, 60)))
        assertEquals(listOf("December 2026", "November 2026"), months.map { times.name(it.first) })
        assertEquals(listOf("Tue 8 Dec", "Tue 1 Dec"), months.first().second.map(times::day))
    }

    @Test
    fun `a month reads well as a message`() {
        val classes = listOf(record(8, 12, 17, 2, 56), record(1, 12, 16, 58, 32))
        assertEquals(
            """
            Rohan's music classes, December 2026
            Tue 1 Dec, 4:58 PM, 30 min
            Tue 8 Dec, 5:02 PM, 1 hr
            Total: 2 classes, 1 hr 30 min
            """.trimIndent(),
            times.message("Rohan's music classes", YearMonth.of(2026, 12), classes, withNames = false),
        )
        assertTrue("Tue 1 Dec, 4:58 PM, Rohan, 30 min" in times.message("All", YearMonth.of(2026, 12), classes, withNames = true))
    }

    @Test
    fun `one class carries its note and exact times`() {
        assertEquals(
            "Music class with Rohan, Tuesday 8 December 2026\n17:02 to 17:58, 56 min\n\nSarali 1 to 5, second speed",
            ClassTimes(india, clock24 = true).message(record(8, 12, 17, 2, 56, note = "Sarali 1 to 5, second speed")),
        )
    }

    @Test
    fun `a new link keeps the student's history`() {
        val before = Student("Rohan")
        val after = before.withNewLink()
        assertEquals(before.id, after.id)
        assertTrue(before.code != after.code && before.key != after.key)
    }
}
