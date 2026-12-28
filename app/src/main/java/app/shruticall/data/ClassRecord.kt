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

/** "56 min" or "1 h 5 min". */
fun lengthText(milliseconds: Long): String {
    val minutes = milliseconds / 60_000
    return when {
        minutes < 1 -> "under a minute"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

/** "6 classes, 5 h 20 min". */
fun totalText(classes: List<ClassRecord>): String =
    "${classes.size} ${if (classes.size == 1) "class" else "classes"}, ${lengthText(classes.sumOf { it.length })}"

/** Puts class times into words. */
class ClassTimes(private val zone: ZoneId, clock24: Boolean) {
    private val time = DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    fun day(record: ClassRecord): String = day.format(at(record.startedAt))

    /** "5:02 PM to 5:58 PM (56 min)". */
    fun span(record: ClassRecord): String =
        "${time.format(at(record.startedAt))} to ${time.format(at(record.endedAt))} (${lengthText(record.length)})"

    /** Newest month first, and the newest class first in each. */
    fun byMonth(classes: List<ClassRecord>): List<Pair<YearMonth, List<ClassRecord>>> =
        classes.sortedByDescending { it.startedAt }.groupBy { YearMonth.from(at(it.startedAt)) }.toList()

    fun name(of: YearMonth): String = month.format(of)

    /** A month as a message, to send to a parent or to work out fees from. Oldest class first. */
    fun message(title: String, of: YearMonth, classes: List<ClassRecord>, withNames: Boolean): String = buildString {
        appendLine("$title, ${name(of)}")
        classes.sortedBy { it.startedAt }.forEach {
            appendLine("${day(it)}, ${if (withNames) "${it.name}, " else ""}${span(it)}")
        }
        append("Total: ${totalText(classes)}")
    }

    /** One class as a message, with its note. */
    fun message(record: ClassRecord): String = buildString {
        appendLine("Music class with ${record.name}, ${day(record)}")
        append(span(record))
        if (record.note.isNotEmpty()) append("\n\n${record.note}")
    }

    private fun at(milliseconds: Long): ZonedDateTime = Instant.ofEpochMilli(milliseconds).atZone(zone)
}
