package app.shruticall.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Records a few seconds of singing and plays it back twice: as sung, then shifted.
 * Uses the same shifter as a call, so it is a fair check of how a voice will sound.
 */
object VoiceTest {
    enum class Step { RECORDING, ORIGINAL, SHIFTED }

    private const val RATE = 48_000
    private const val SECONDS = 6
    private const val BLOCK = RATE / 100

    suspend fun run(semitones: Int, onStep: (Step) -> Unit) {
        onStep(Step.RECORDING)
        val sung = record()
        onStep(Step.ORIGINAL)
        play(sung)
        onStep(Step.SHIFTED)
        play(shift(sung, semitones))
    }

    @SuppressLint("MissingPermission") // The screen asks for the microphone before calling this.
    private suspend fun record(): ShortArray = withContext(Dispatchers.IO) {
        val smallest = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(smallest, BLOCK * 8),
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { "The microphone is busy" }
        try {
            recorder.startRecording()
            val sound = ShortArray(RATE * SECONDS)
            var filled = 0
            while (filled < sound.size) {
                ensureActive()
                val got = recorder.read(sound, filled, minOf(BLOCK * 4, sound.size - filled))
                check(got > 0) { "The microphone stopped" }
                filled += got
            }
            sound
        } finally {
            recorder.release()
        }
    }

    private suspend fun shift(sound: ShortArray, semitones: Int): ShortArray = withContext(Dispatchers.Default) {
        val shifter = VoiceShifter(RATE).apply { setSemitones(semitones.toDouble()) }
        val block = FloatArray(BLOCK)
        val out = ShortArray(sound.size)
        for (start in 0..sound.size - BLOCK step BLOCK) {
            for (i in 0 until BLOCK) block[i] = sound[start + i].toFloat()
            shifter.process(block, BLOCK)
            for (i in 0 until BLOCK) out[start + i] = block[i].coerceIn(-32768f, 32767f).toInt().toShort()
        }
        out
    }

    private suspend fun play(sound: ShortArray) = withContext(Dispatchers.IO) {
        val smallest = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val player = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(smallest, BLOCK * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            player.play()
            var sent = 0
            while (sent < sound.size) {
                ensureActive()
                val took = player.write(sound, sent, minOf(BLOCK * 4, sound.size - sent))
                if (took <= 0) break
                sent += took
            }
            player.stop() // Lets what is already queued finish.
        } finally {
            player.release()
        }
    }
}
