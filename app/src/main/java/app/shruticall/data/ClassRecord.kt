package app.shruticall.data

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One class that took place, as this phone saw it. Times are in milliseconds since 1970. */
data class ClassRecord(
    val id: Long,
    /** Whose class it was: the student's ID on a teacher's phone, the class code on a student's. */
    val key: String,
    val role: Role,
    /** The other person. */
    val name: String,
    val startedAt: Long,
    val endedAt: Long,
    val mySa: Shruti,
    val otherSa: Shruti,
    /** What was taught, and what to practise. */
    val note: String = "",
) {
    val length: Long get() = (endedAt - startedAt).coerceAtLeast(0)
}

private const val MINUTE = 60_000L

/** Classes are counted in half hours, so this goes to the nearest one: 45 minutes is 2, 14 minutes is 0. */
private fun halfHours(milliseconds: Long): Long = (milliseconds + 15 * MINUTE) / (30 * MINUTE)

private fun halfHoursText(count: Long): String = listOfNotNull(
    if (count >= 2) "${count / 2} hr" else null,
    if (count % 2 == 1L) "30 min" else null,
).joinToString(" ")

/** For lists: "30 min", "1 hr" or "1 hr 30 min". */
fun roundedText(milliseconds: Long): String =
    halfHours(milliseconds).let { if (it == 0L) "Under 15 min" else halfHoursText(it) }

/** For the details of one class: "55 min 48 sec". */
fun exactText(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return listOf(seconds / 3600 to "hr", seconds / 60 % 60 to "min", seconds % 60 to "sec")
        .filter { (count, _) -> count > 0 }
        .joinToString(" ") { (count, unit) -> "$count $unit" }
        .ifEmpty { "0 sec" }
}

/** "6 classes, 5 hr 30 min", adding up the same rounded lengths that the list shows. */
fun totalText(classes: List<ClassRecord>): String {
    val count = "${classes.size} ${if (classes.size == 1) "class" else "classes"}"
    val halves = classes.sumOf { halfHours(it.length) }
    return if (halves == 0L) count else "$count, ${halfHoursText(halves)}"
}

/** Puts class times into words. */
class ClassTimes(private val zone: ZoneId, clock24: Boolean) {
    private val time = DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val fullDay = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    fun day(record: ClassRecord): String = day.format(at(record.startedAt))

    fun fullDay(record: ClassRecord): String = fullDay.format(at(record.startedAt))

    fun start(record: ClassRecord): String = time.format(at(record.startedAt))

    fun end(record: ClassRecord): String = time.format(at(record.endedAt))

    fun name(of: YearMonth): String = month.format(of)

    /** Newest month first, and the newest class first in each. */
    fun byMonth(classes: List<ClassRecord>): List<Pair<YearMonth, List<ClassRecord>>> =
        classes.sortedByDescending { it.startedAt }.groupBy { YearMonth.from(at(it.startedAt)) }.toList()

    /** A month as a message, for a parent or for working out fees. Oldest class first. */
    fun message(title: String, of: YearMonth, classes: List<ClassRecord>, withNames: Boolean): String = buildString {
        appendLine("$title, ${name(of)}")
        classes.sortedBy { it.startedAt }.forEach {
            appendLine(listOfNotNull(day(it), start(it), it.name.takeIf { withNames }, roundedText(it.length)).joinToString(", "))
        }
        append("Total: ${totalText(classes)}")
    }

    /** One class as a message, with everything there is to say about it. */
    fun message(record: ClassRecord): String = buildString {
        appendLine("Music class with ${record.name}, ${fullDay(record)}")
        append("${start(record)} to ${end(record)}, ${exactText(record.length)}")
        if (record.note.isNotEmpty()) append("\n\n${record.note}")
    }

    private fun at(milliseconds: Long): ZonedDateTime = Instant.ofEpochMilli(milliseconds).atZone(zone)
}
