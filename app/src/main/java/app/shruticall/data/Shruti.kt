package app.shruticall.data

/**
 * Where someone's Sa sits.
 *
 * [note] counts up from C (0) to B (11). [high] is true for most women and children, whose Sa is
 * higher than a man's even when it has the same name.
 */
data class Shruti(val note: Int, val high: Boolean) {

    /** The real pitch as a MIDI number, so a man's C and a child's C are an octave apart. */
    val midi: Int
        get() = if (high) {
            if (note >= 4) 48 + note else 60 + note // E3 up to D#4
        } else {
            if (note <= 7) 48 + note else 36 + note // G#2 up to G3
        }

    val name: String get() = NAMES[note]
    val kattai: String get() = KATTAI[note]

    /** Short number for links and messages. */
    val code: Int get() = if (high) note + 12 else note

    companion object {
        val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val KATTAI = listOf("1", "1½", "2", "2½", "3", "4", "4½", "5", "5½", "6", "6½", "7")

        fun fromCode(code: Int): Shruti? = if (code in 0..23) Shruti(code % 12, code >= 12) else null
    }
}

/** Beyond this the voice starts to sound unnatural, so the next octave is used instead. */
private const val WIDEST_SHIFT = 9

/**
 * How many semitones to move the teacher's voice so that it lands on the student's Sa.
 * The student's own voice moves by the same amount the other way.
 *
 * [otherOctave] picks the same note an octave away, which is often a smaller, more natural move:
 * a teacher in C and a student in G can meet at +7 or at -5.
 */
fun shiftFor(teacher: Shruti, student: Shruti, otherOctave: Boolean = false): Int {
    var shift = student.midi - teacher.midi
    while (shift > WIDEST_SHIFT) shift -= 12
    while (shift < -WIDEST_SHIFT) shift += 12
    if (otherOctave) shift += if (shift > 0) -12 else 12
    return shift
}

/** "+7", "0" or "−5". */
fun signed(semitones: Int): String = when {
    semitones > 0 -> "+$semitones"
    semitones < 0 -> "−${-semitones}"
    else -> "0"
}
