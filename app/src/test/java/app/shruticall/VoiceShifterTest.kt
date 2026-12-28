package app.shruticall

import app.shruticall.audio.ShiftProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Feeds the shifter the way a call does: 10 ms at a time, 16-bit range floats in a native buffer. */
class VoiceShifterTest {

    @Test
    fun `moves a sung note by exactly the shift`() {
        for (rate in listOf(16_000, 48_000)) for (hz in listOf(98.0, 130.81, 196.0, 293.66, 440.0)) for (shift in listOf(-7, -5, 3, 7)) {
            val out = shifted(note(rate, hz), rate, shift.toDouble())
            val want = hz * 2.0.pow(shift / 12.0)
            val cents = 1200 * ln(pitch(out, rate, want) / want) / ln(2.0)
            assertTrue("$hz Hz by $shift at $rate was $cents cents off", abs(cents) < 6)
        }
    }

    @Test
    fun `leaves the sound alone when the shift is zero`() {
        val sung = note(48_000, 196.0)
        assertTrue(sung.contentEquals(shifted(sung, 48_000, 0.0)))
    }

    @Test
    fun `turning the shift on and off does not click`() {
        val rate = 48_000
        val sung = note(rate, 196.0)
        val out = run(sung, rate) { block, processor -> processor.semitones = if ((block / 20) % 2 == 0) 0.0 else 7.0 }
        fun steepest(x: FloatArray) = (rate / 10 until x.size).maxOf { abs(x[it] - x[it - 1]) }
        assertTrue(steepest(out) < 1.8f * steepest(sung))
    }

    @Test
    fun `stays quiet when nobody sings`() {
        val out = shifted(FloatArray(48_000), 48_000, 7.0)
        assertEquals(0f, out.maxOf { abs(it) }, 0f)
    }

    private fun shifted(sound: FloatArray, rate: Int, semitones: Double) = run(sound, rate) { _, p -> p.semitones = semitones }

    private fun run(sound: FloatArray, rate: Int, before: (block: Int, ShiftProcessor) -> Unit): FloatArray {
        val processor = ShiftProcessor("test")
        val n = rate / 100
        val buffer = ByteBuffer.allocateDirect(n * 4)
        val out = sound.copyOf()
        for (block in 0 until sound.size / n) {
            before(block, processor)
            buffer.order(ByteOrder.nativeOrder()).asFloatBuffer().put(sound, block * n, n)
            processor.processAudio(numBands = n / 160, numFrames = n, buffer = buffer)
            buffer.order(ByteOrder.nativeOrder()).asFloatBuffer().get(out, block * n, n)
        }
        return out
    }

    private fun note(rate: Int, hz: Double): FloatArray = FloatArray(rate) { i ->
        var v = 0.0
        var h = 1
        while (h <= 20 && h * hz < 0.4 * rate) {
            v += sin(2 * PI * h * hz * i / rate) / h
            h++
        }
        (9000 * v).toFloat()
    }

    /** Pitch near [expected] by how well the wave lines up with itself. */
    private fun pitch(x: FloatArray, rate: Int, expected: Double): Double {
        val from = x.size / 2
        val n = rate / 10
        fun match(lag: Int): Double {
            var xy = 0.0
            var xx = 0.0
            var yy = 0.0
            for (i in from until from + n) {
                xy += x[i] * x[i + lag]
                xx += x[i] * x[i]
                yy += x[i + lag] * x[i + lag]
            }
            return xy / sqrt(xx * yy)
        }
        // Compare over several cycles so that a sample's rounding hardly matters.
        val cycles = 8
        val around = (rate * cycles / expected).toInt()
        val best = (around * 95 / 100..around * 105 / 100).maxByOrNull(::match)!!
        val (l, c, r) = listOf(match(best - 1), match(best), match(best + 1))
        return rate * cycles / (best + 0.5 * (l - r) / (l - 2 * c + r))
    }
}
