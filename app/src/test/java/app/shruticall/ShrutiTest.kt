package app.shruticall

import app.shruticall.data.Shruti
import app.shruticall.data.shiftFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShrutiTest {
    private val manInC = Shruti(0, high = false)
    private val womanInG = Shruti(7, high = true)

    @Test
    fun `teacher in C and student in G are a fifth apart`() {
        assertEquals(7, shiftFor(manInC, womanInG))
        assertEquals(-7, shiftFor(womanInG, manInC))
        assertEquals(-5, shiftFor(manInC, womanInG, otherOctave = true))
    }

    @Test
    fun `same note an octave apart needs no shift`() {
        assertEquals(0, shiftFor(manInC, Shruti(0, high = true)))
    }

    @Test
    fun `every pair lands on the student's Sa without a wild jump`() {
        for (t in 0..23) for (s in 0..23) for (other in listOf(false, true)) {
            val teacher = Shruti.fromCode(t)!!
            val student = Shruti.fromCode(s)!!
            val shift = shiftFor(teacher, student, other)
            assertEquals("$teacher to $student", 0, Math.floorMod(teacher.midi + shift - student.midi, 12))
            assertTrue("$teacher to $student moved $shift", shift in -12..12)
        }
    }

    @Test
    fun `pitches sit where voices really are`() {
        assertEquals(48, manInC.midi) // C3
        assertEquals(55, womanInG.midi) // G3
        for (code in 0..23) {
            val sa = Shruti.fromCode(code)!!
            assertEquals(code, sa.code)
            assertTrue(sa.midi in if (sa.high) 52..63 else 44..55)
        }
        assertNull(Shruti.fromCode(24))
        assertNull(Shruti.fromCode(-1))
    }
}
