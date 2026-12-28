package app.shruticall

import app.shruticall.data.ClassRecord
import app.shruticall.data.ClassTimes
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.Student
import app.shruticall.data.lengthText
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
    fun `lengths read naturally`() {
        assertEquals("under a minute", lengthText(59_999))
        assertEquals("1 min", lengthText(60_000))
        assertEquals("59 min", lengthText(59 * 60_000L + 59_999))
        assertEquals("1 h", lengthText(3_600_000))
        assertEquals("1 h 5 min", lengthText(65 * 60_000L))
    }

    @Test
    fun `totals add up the real time, not the rounded lengths`() {
        val half = record(1, 12, 17, 0, 1).let { it.copy(endedAt = it.startedAt + 90_000) }
        assertEquals("2 classes, 3 min", totalText(listOf(half, half)))
        assertEquals("1 class, 1 min", totalText(listOf(half)))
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
        val classes = listOf(record(8, 12, 17, 2, 56), record(1, 12, 16, 58, 65))
        assertEquals(
            """
            Rohan's music classes, December 2026
            Tue 1 Dec, 4:58 PM to 6:03 PM (1 h 5 min)
            Tue 8 Dec, 5:02 PM to 5:58 PM (56 min)
            Total: 2 classes, 2 h 1 min
            """.trimIndent(),
            times.message("Rohan's music classes", YearMonth.of(2026, 12), classes, withNames = false),
        )
        assertTrue("Tue 1 Dec, Rohan, 4:58 PM" in times.message("All my classes", YearMonth.of(2026, 12), classes, withNames = true))
    }

    @Test
    fun `one class carries its note`() {
        assertEquals(
            "Music class with Rohan, Tue 8 Dec\n17:02 to 17:58 (56 min)\n\nSarali 1 to 5, second speed",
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
