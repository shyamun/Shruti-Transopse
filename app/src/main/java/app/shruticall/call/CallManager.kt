package app.shruticall.call

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import app.shruticall.BuildConfig
import app.shruticall.audio.Earphones
import app.shruticall.audio.ShiftProcessor
import app.shruticall.data.ClassLink
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.Store
import app.shruticall.data.shiftFor
import app.shruticall.widget.ShiftWidget
import io.livekit.android.AudioOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.audio.AudioProcessorOptions
import io.livekit.android.events.DisconnectReason
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioPresets
import io.livekit.android.room.participant.AudioTrackPublishDefaults
import io.livekit.android.room.participant.VideoTrackPublishDefaults
import io.livekit.android.room.track.LocalAudioTrackOptions
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoPreset169
import io.livekit.android.room.track.VideoTrack
import io.livekit.android.token.DevelopmentTokenServerOptions
import io.livekit.android.token.TokenRequestOptions
import io.livekit.android.token.TokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The one call the phone can be in.
 *
 * All shifting happens on the student's phone: the teacher's voice moves to the student's Sa on its
 * way in, and the student's voice moves to the teacher's Sa on its way out. So everything on the
 * network is in the teacher's Sa, and the teacher's phone has nothing to do.
 *
 * It outlives the screen on purpose. [CallService] keeps the app running while a call is on, and the
 * screen, the notification and the widget all just follow [state].
 */
object CallManager {

    enum class Phase { IDLE, CONNECTING, WAITING, IN_CLASS, RECONNECTING }

    data class State(
        val phase: Phase = Phase.IDLE,
        val role: Role = Role.STUDENT,
        val mySa: Shruti = Shruti(0, false),
        val otherSa: Shruti? = null,
        val otherName: String? = null,
        /** Student's switch: hear and be heard through the shift. */
        val shiftOn: Boolean = true,
        val otherOctave: Boolean = false,
        /** The teacher has asked to hear the student's real voice for a moment. */
        val originalWanted: Boolean = false,
        /** On the teacher's phone: how far the student's phone says it is shifting. */
        val studentShift: Int = 0,
        val micOn: Boolean = true,
        val cameraOn: Boolean = false,
        val earphones: Earphones = Earphones.NONE,
        /** The call began with earphones in, so echo removal is off. */
        val startedWithEarphones: Boolean = false,
        /** When the other person arrived, on the [SystemClock.elapsedRealtime] clock. */
        val startedAt: Long = 0,
        val localVideo: VideoTrack? = null,
        val remoteVideo: VideoTrack? = null,
        /** Why the last call ended, if it needs saying. */
        val message: String? = null,
    ) {
        /** Semitones between the two shrutis, whether or not the switch is on. */
        val gap: Int
            get() {
                val teacher = (if (role == Role.TEACHER) mySa else otherSa) ?: return 0
                val student = (if (role == Role.TEACHER) otherSa else mySa) ?: return 0
                return shiftFor(teacher, student, otherOctave)
            }
    }

    private const val TAG = "CallManager"
    private const val TOPIC = "shruti"

    /** An empty room still uses up LiveKit minutes, so don't sit in one for long. */
    private const val ALONE_LIMIT_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow(State())
    val state: StateFlow<State> = current.asStateFlow()

    private var app: Context? = null
    private var room: Room? = null
    private var callJob: Job? = null
    private var aloneJob: Job? = null
    private var cameraPaused = false
    private var incoming = ShiftProcessor("incoming voice")
    private var outgoing = ShiftProcessor("outgoing voice")

    // ---- joining and leaving ----

    /** Call only with the microphone permission granted and the app on screen. */
    fun join(context: Context, link: ClassLink, role: Role, studentName: String? = null) {
        if (current.value.phase != Phase.IDLE) return
        val appContext = context.applicationContext
        val store = Store(appContext)
        val me = store.profile ?: return
        val earphones = Earphones.connected(appContext)
        app = appContext
        current.value = State(
            phase = Phase.CONNECTING,
            role = role,
            mySa = me.sa,
            otherSa = if (role == Role.STUDENT) link.teacherSa else null,
            otherName = if (role == Role.STUDENT) link.teacher else studentName,
            shiftOn = store.shiftOn,
            otherOctave = store.otherOctave,
            earphones = earphones,
            startedWithEarphones = earphones != Earphones.NONE,
        )
        ContextCompat.startForegroundService(appContext, Intent(appContext, CallService::class.java))
        audioManager(appContext).registerAudioDeviceCallback(deviceWatcher, null)
        callJob = scope.launch {
            try {
                connect(appContext, link, me, earphones)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not join", e)
                end(
                    if (role == Role.TEACHER) {
                        "Couldn't start the class. Check your internet, then the class server ID."
                    } else {
                        "Couldn't join the class. Check your internet, or ask your teacher for a new link."
                    },
                )
            }
        }
    }

    private suspend fun connect(context: Context, link: ClassLink, me: Profile, earphones: Earphones) = coroutineScope {
        val address = DevelopmentTokenServerOptions(baseUrl = BuildConfig.TOKEN_SERVER.ifEmpty { null })
        val pass = TokenSource.fromDevelopmentTokenServer(link.server, address)
            .fetch(
                TokenRequestOptions(
                    roomName = link.code,
                    participantName = me.name,
                    participantIdentity = me.id,
                ),
            )
            .getOrThrow()
        val newRoom = createRoom(context, earphones, shifts = current.value.role == Role.STUDENT)
        room = newRoom
        applyShift()
        launch { newRoom.events.collect { onEvent(it) } }
        newRoom.connect(pass.serverUrl, pass.participantToken)
        newRoom.localParticipant.setMicrophoneEnabled(true)
        onPeopleChanged()
    }

    private fun createRoom(context: Context, earphones: Earphones, shifts: Boolean): Room {
        incoming = ShiftProcessor("incoming voice").apply { active = shifts }
        outgoing = ShiftProcessor("outgoing voice").apply { active = shifts }
        return LiveKit.create(
            appContext = context,
            options = RoomOptions(
                adaptiveStream = true,
                dynacast = true,
                // Call clean-up is made for speech. It treats a held Sa or a tanpura as noise and
                // pumps the volume up and down, so only echo removal stays, and only when needed.
                audioTrackCaptureDefaults = LocalAudioTrackOptions(
                    noiseSuppression = false,
                    echoCancellation = earphones == Earphones.NONE,
                    autoGainControl = false,
                    highPassFilter = false,
                    typingNoiseDetection = false,
                ),
                audioTrackPublishDefaults = AudioTrackPublishDefaults(
                    audioBitrate = AudioPresets.MUSIC_HIGH_QUALITY.maxBitrate,
                    dtx = false, // Otherwise soft notes get cut.
                ),
                videoTrackCaptureDefaults = LocalVideoTrackOptions(captureParams = VideoPreset169.H360.capture),
                videoTrackPublishDefaults = VideoTrackPublishDefaults(
                    videoEncoding = VideoPreset169.H360.encoding,
                    simulcast = false,
                ),
            ),
            overrides = LiveKitOverrides(
                audioOptions = AudioOptions(
                    audioProcessorOptions = AudioProcessorOptions(
                        capturePostProcessor = outgoing,
                        renderPreProcessor = incoming,
                    ),
                    javaAudioDeviceModuleCustomizer = { builder ->
                        builder.setUseHardwareNoiseSuppressor(false)
                        if (earphones != Earphones.NONE) builder.setUseHardwareAcousticEchoCanceler(false)
                        if (earphones == Earphones.WIRED) builder.setAudioSource(MediaRecorder.AudioSource.MIC)
                    },
                ),
            ),
        )
    }

    fun leave() = end(null)

    private fun end(message: String?) {
        val old = room
        room = null
        callJob?.cancel()
        aloneJob?.cancel()
        cameraPaused = false
        incoming.active = false
        outgoing.active = false
        app?.let { audioManager(it).unregisterAudioDeviceCallback(deviceWatcher) }
        current.value = State(message = message)
        app?.let(ShiftWidget::refresh)
        if (old != null) {
            old.disconnect()
            scope.launch {
                delay(600) // Give the video views time to let go first.
                old.release()
            }
        }
    }

    fun clearMessage() = current.update { it.copy(message = null) }

    // ---- what the other phone does ----

    private fun onEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected, is RoomEvent.Reconnected -> onPeopleChanged()
            is RoomEvent.Reconnecting -> current.update { it.copy(phase = Phase.RECONNECTING) }
            is RoomEvent.Disconnected -> if (event.reason != DisconnectReason.CLIENT_INITIATED) {
                end(
                    if (event.reason == DisconnectReason.DUPLICATE_IDENTITY) {
                        "You joined this class again from another screen."
                    } else {
                        "The call dropped. Join again to carry on."
                    },
                )
            }
            is RoomEvent.TrackSubscribed, is RoomEvent.TrackUnsubscribed,
            is RoomEvent.TrackMuted, is RoomEvent.TrackUnmuted,
            -> refreshRemoteVideo()
            is RoomEvent.DataReceived -> if (event.topic == TOPIC) onMessage(event.data)
            else -> Unit
        }
    }

    private fun onPeopleChanged() {
        val live = room ?: return
        val other = live.remoteParticipants.values.firstOrNull()
        aloneJob?.cancel()
        if (other == null) {
            current.update { it.copy(phase = Phase.WAITING, startedAt = 0, originalWanted = false, studentShift = 0) }
            aloneJob = scope.launch {
                delay(ALONE_LIMIT_MS)
                end("Left the class because nobody else was there for 10 minutes.")
            }
        } else {
            current.update {
                it.copy(
                    phase = Phase.IN_CLASS,
                    otherName = other.name?.takeIf(String::isNotBlank) ?: it.otherName,
                    startedAt = if (it.startedAt == 0L) SystemClock.elapsedRealtime() else it.startedAt,
                )
            }
            send(JSONObject().put("type", "hello").put("sa", current.value.mySa.code))
        }
        refreshRemoteVideo()
        applyShift()
    }

    private fun onMessage(data: ByteArray) {
        val message = runCatching { JSONObject(String(data, Charsets.UTF_8)) }.getOrNull() ?: return
        val role = current.value.role
        when (message.optString("type")) {
            "hello" -> Shruti.fromCode(message.optInt("sa", -1))?.let { sa ->
                current.update { it.copy(otherSa = sa) }
            }
            "original" -> if (role == Role.STUDENT) {
                current.update { it.copy(originalWanted = message.optBoolean("on")) }
            }
            "shift" -> if (role == Role.TEACHER) {
                current.update { it.copy(studentShift = message.optInt("semitones")) }
                return // Nothing to change on this side, and answering would loop.
            }
            else -> return
        }
        applyShift()
    }

    private fun send(message: JSONObject) {
        val live = room ?: return
        scope.launch {
            live.localParticipant.publishData(message.toString().toByteArray(Charsets.UTF_8), topic = TOPIC)
                .onFailure { Log.w(TAG, "Message not sent", it) }
        }
    }

    // ---- the shift ----

    private fun applyShift() {
        val now = current.value
        if (now.role == Role.STUDENT) {
            val shift = if (now.shiftOn) now.gap else 0
            incoming.semitones = shift.toDouble()
            outgoing.semitones = if (now.originalWanted) 0.0 else -shift.toDouble()
            if (now.phase == Phase.IN_CLASS) send(JSONObject().put("type", "shift").put("semitones", shift))
        }
        app?.let(ShiftWidget::refresh)
    }

    /** The student's switch. Also works from the widget with no call on: the choice is remembered. */
    fun setShift(context: Context, on: Boolean) {
        app = context.applicationContext
        Store(context).shiftOn = on
        current.update { it.copy(shiftOn = on) }
        applyShift()
    }

    fun toggleShift(context: Context) = setShift(context, !Store(context).shiftOn)

    fun setOtherOctave(context: Context, on: Boolean) {
        Store(context).otherOctave = on
        current.update { it.copy(otherOctave = on) }
        applyShift()
    }

    /** The teacher's switch: hear the student's real voice, to judge tone and strain. */
    fun askForOriginal(on: Boolean) {
        current.update { it.copy(originalWanted = on) }
        send(JSONObject().put("type", "original").put("on", on))
    }

    // ---- microphone, camera, earphones ----

    fun toggleMic() {
        val live = room ?: return
        val on = !current.value.micOn
        current.update { it.copy(micOn = on) }
        scope.launch { live.localParticipant.setMicrophoneEnabled(on) }
    }

    /** Call only with the camera permission granted. */
    fun toggleCamera() = setCamera(!current.value.cameraOn)

    private fun setCamera(on: Boolean) {
        val live = room ?: return
        current.update { it.copy(cameraOn = on, localVideo = null) }
        scope.launch {
            val worked = runCatching { live.localParticipant.setCameraEnabled(on) }.getOrDefault(false)
            val track = if (on && worked) {
                live.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
            } else {
                null
            }
            current.update { if (it.phase == Phase.IDLE) it else it.copy(cameraOn = track != null, localVideo = track) }
        }
    }

    /** Android stops the camera in the background, so switch it off cleanly. The sound carries on. */
    fun pauseCamera() {
        if (!current.value.cameraOn) return
        cameraPaused = true
        setCamera(false)
    }

    fun resumeCamera() {
        if (!cameraPaused) return
        cameraPaused = false
        setCamera(true)
    }

    private fun refreshRemoteVideo() {
        val camera = room?.remoteParticipants?.values?.firstOrNull()?.getTrackPublication(Track.Source.CAMERA)
        val track = camera?.takeIf { !it.muted }?.track as? VideoTrack
        current.update { it.copy(remoteVideo = track) }
    }

    fun prepareVideoView(view: TextureViewRenderer) {
        room?.initVideoRenderer(view)
    }

    private val deviceWatcher = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = check()

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = check()

        private fun check() {
            val context = app ?: return
            current.update { it.copy(earphones = Earphones.connected(context)) }
        }
    }

    private fun audioManager(context: Context) = context.getSystemService(AudioManager::class.java)
}
