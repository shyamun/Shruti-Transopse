package app.shruticall.audio

import io.livekit.android.audio.AudioProcessorInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plugs [VoiceShifter] into a LiveKit call.
 *
 * LiveKit calls [processAudio] every 10 ms on its audio thread with one mono frame, and carries on
 * with whatever is left in the buffer.
 */
class ShiftProcessor(private val label: String) : AudioProcessorInterface {

    /** Can be changed at any time from any thread. 0 leaves the sound untouched. */
    @Volatile
    var semitones: Double = 0.0

    /**
     * False lets sound through without any work: on the teacher's phone, and once a call is over.
     * WebRTC holds on to the last processor it was given, so a finished one must do nothing.
     */
    @Volatile
    var active: Boolean = true

    private var shifter: VoiceShifter? = null
    private var rate = 0
    private var frame = FloatArray(480)

    override fun isEnabled(): Boolean = true

    override fun getName(): String = label

    // The frame length says the sample rate, so there is nothing to set up ahead of time.
    override fun initializeAudioProcessing(sampleRateHz: Int, numChannels: Int) = Unit

    override fun resetAudioProcessing(newRate: Int) = Unit

    override fun processAudio(numBands: Int, numFrames: Int, buffer: ByteBuffer) {
        if (!active) return
        val samples = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val n = minOf(numFrames, samples.remaining())
        if (n <= 0) return
        if (frame.size < n) frame = FloatArray(n)
        val live = shifterFor(n * 100)
        live.setSemitones(semitones)
        samples.get(frame, 0, n)
        live.process(frame, n)
        samples.rewind()
        samples.put(frame, 0, n)
    }

    private fun shifterFor(sampleRate: Int): VoiceShifter {
        val current = shifter
        if (current != null && rate == sampleRate) return current
        rate = sampleRate
        return VoiceShifter(sampleRate).also { shifter = it }
    }
}
