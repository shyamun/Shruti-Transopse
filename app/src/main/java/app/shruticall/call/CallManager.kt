package app.shruticall.call

import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import app.shruticall.audio.Earphones
import app.shruticall.audio.ShiftProcessor
import app.shruticall.data.ClassLink
import app.shruticall.data.ClassRecord
import app.shruticall.data.History
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.Store
import app.shruticall.data.Student
import app.shruticall.data.shiftFor
import app.shruticall.widget.ShiftWidget
import io.livekit.android.AudioOptions
import io.livekit.android.ConnectOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.annotations.Beta
import io.livekit.android.audio.AudioProcessorOptions
import io.livekit.android.e2ee.BaseKeyProvider
import io.livekit.android.e2ee.E2EEOptions
import io.livekit.android.events.DisconnectReason
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioPresets
import io.livekit.android.room.participant.AudioTrackPublishDefaults
import io.livekit.android.room.participant.LocalParticipant
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.participant.VideoTrackPublishDefaults
import io.livekit.android.room.track.LocalAudioTrackOptions
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoPreset169
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import livekit.LivekitModels
import livekit.org.webrtc.RTCStats
import livekit.org.webrtc.RTCStatsReport
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume

/**
 * The one call the phone can be in.
 *
 * All shifting happens on the student's phone: the teacher's voice moves to the student's Sa on its
 * way in, and the student's voice moves to the teacher's Sa on its way out. So everything on the
 * network is in the teacher's Sa, and the teacher's phone has nothing to do.
 *
 * Everything is encrypted with the key in the class link before it leaves the phone. The server, which is
 * LiveKit's software, passes it on without being able to hear, see or read it.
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
        /** Whether they hear the other person transposed to their own Sa. If not, they hear the original. */
        val transposed: Boolean = true,
        val otherOctave: Boolean = false,
        /** On the student's phone, which does all the shifting: the teacher has switched to the original. */
        val teacherHearsOriginal: Boolean = false,
        /** On the teacher's phone: how far apart the student's phone says the two of them are. */
        val studentGap: Int? = null,
        val micOn: Boolean = true,
        val cameraOn: Boolean = false,
        val earphones: Earphones = Earphones.NONE,
        /** The call began with earphones in, so echo removal is off. */
        val startedWithEarphones: Boolean = false,
        /** When the other person arrived, on the [SystemClock.elapsedRealtime] clock. */
        val startedAt: Long = 0,
        val localVideo: VideoTrack? = null,
        val remoteVideo: VideoTrack? = null,
        /** The other person has switched their microphone off. */
        val otherMuted: Boolean = false,
        /** Sound is coming from the other person right now. */
        val otherSinging: Boolean = false,
        /** On the teacher's phone: the link to this class, to send again if the student doesn't show up. */
        val link: ClassLink? = null,
        /** A third person who opened this class link during the call. */
        val visitor: String? = null,
        /** They are still here, and can hear everything. */
        val visitorHere: Boolean = false,
        /**
         * Someone is connected who hasn't said hello. This app always does if it has the class key, so
         * most likely they don't have it, and then they can't hear, see or read anything.
         */
        val unknownHere: Boolean = false,
        /** What the teacher wrote about this class. Both phones keep it in their history. */
        val note: String = "",
        /** Why the last call ended, if it needs saying. */
        val message: String? = null,
    ) {
        /** How far the other person's voice moves on its way to this listener, unless they listen to the original. */
        val shift: Int get() = if (role == Role.STUDENT) gap else -(studentGap ?: gap)

        /** Semitones from the teacher's Sa up to the student's. */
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

    /**
     * How long the class server may take to answer before this starts a new call. It gets longer each time, because at
     * first a very slow network looks no different.
     */
    private val PATIENCE_MS = listOf(3_000L, 6_000L, 12_000L)

    /** How long the connection may take to open after that. Some networks let only the slowest way through. */
    private const val OPEN_LIMIT_MS = 20_000L

    /** How long to go on trying when a call has lost its connection. Restarting a router takes a few minutes. */
    const val COME_BACK_LIMIT_MS = 5 * 60_000L
    private const val COME_BACK_GAP_MS = 2_000L

    /** What a class server says when asking again won't help. */
    private val FINAL_ANSWERS = setOf(ClassServer.SIGNED_OUT, "not_opened", "full")

    /** How often to say hello to someone who hasn't answered, and when to decide they can't. */
    private const val HELLO_GAP_MS = 2_000L
    private const val HELLO_TRIES = 6

    /** How often the history is told that the class is still on. A phone that dies loses no more than this. */
    private const val RECORD_GAP_MS = 15_000L

    const val NOTE_LIMIT = 1000

    /** The connection is gone, or one half of it never came up. Only a new call helps. */
    private class BrokenException(message: String) : Exception(message)

    /** Someone else in the class. Being able to send a hello shows that their phone has the key. */
    private data class Person(val name: String, val role: Role, val sa: Shruti)

    private val byArrival = compareBy<Participant>({ it.joinedAt }, { it.identity?.value })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** A full phone must not end a class just because the history can't be saved. */
    private val historyTrouble = CoroutineExceptionHandler { _, e -> Log.w(TAG, "Class history not saved", e) }

    private val current = MutableStateFlow(State())
    val state: StateFlow<State> = current.asStateFlow()

    private var app: Context? = null
    private var me: Profile? = null
    private var room: Room? = null
    private val people = mutableMapOf<Participant.Identity, Person>()

    /** The teacher on a student's phone, the student on a teacher's. */
    private var other: Participant.Identity? = null

    /** Done once sound gets through both ways. Until then nothing else may be sent. See [startSending]. */
    private var up = CompletableDeferred<Unit>()
    private var callJob: Job? = null
    private var helloJob: Job? = null
    private var aloneJob: Job? = null
    private var student: Student? = null
    private var classCode = ""
    private var record: Deferred<ClassRecord>? = null
    private var recordJob: Job? = null
    private var stopWatchingEarphones: () -> Unit = {}
    private var onScreen = true
    private var cameraPaused = false
    private val cameraChange = Mutex()
    private var incoming = ShiftProcessor("incoming voice")
    private var outgoing = ShiftProcessor("outgoing voice")

    // ---- joining and leaving ----

    /** Call only with the microphone permission granted and the app on screen. */
    fun join(context: Context, link: ClassLink, role: Role, student: Student? = null) {
        if (current.value.phase != Phase.IDLE) return
        val appContext = context.applicationContext
        val store = Store(appContext)
        val profile = store.profile ?: return
        app = appContext
        me = profile
        this.student = student
        classCode = link.code
        up = CompletableDeferred()
        current.value = State(
            phase = Phase.CONNECTING,
            role = role,
            mySa = profile.sa,
            otherSa = if (role == Role.STUDENT) link.teacherSa else null,
            otherName = if (role == Role.STUDENT) link.teacher else student?.name,
            transposed = store.transposed,
            otherOctave = store.otherOctave,
            earphones = Earphones.connected(appContext),
            link = link.takeIf { role == Role.TEACHER },
        )
        ContextCompat.startForegroundService(appContext, Intent(appContext, CallService::class.java))
        stopWatchingEarphones = Earphones.watch(appContext) { now -> current.update { it.copy(earphones = now) } }
        callJob = scope.launch {
            try {
                stayInClass(appContext, link, profile)
            } catch (e: Exception) {
                ensureActive() // [end] was quicker.
                Log.w(TAG, "Could not join", e)
                end(whyNot(e, role))
            }
        }
    }

    private fun whyNot(problem: Exception, role: Role): String? = when (problem) {
        is RefusedException -> when (problem.why) {
            ClassServer.SIGNED_OUT -> null // The app asks for a new sign-in by itself.
            "not_opened" -> if (role == Role.TEACHER) {
                "This Google account can't teach on your class server. Ask the server's owner to add it."
            } else {
                "This class isn't open. Try again when your teacher has started it, or ask them for a new link."
            }
            "full" -> "Two people are already in this class. If one of them is you on another phone, leave it there first."
            else -> "The class server has a problem. Try again in a minute. (${problem.why})"
        }
        is UnknownServerException -> if (role == Role.TEACHER) {
            "LiveKit doesn't know your token server ID. Tap your picture, then Class server, and paste it again."
        } else {
            "LiveKit doesn't accept this class link. Ask your teacher to check their class server and send the link again."
        }
        is IOException -> "Couldn't reach the class server. Check your internet and try again."
        else -> "The class server answered, but the call didn't connect. Try again, or try another network. (${problem.message})"
    }

    /**
     * Makes a call, and a new one whenever that breaks down, until [end] cancels this. Throws if it can't get into the
     * class, or not back into it.
     */
    private suspend fun stayInClass(context: Context, link: ClassLink, me: Profile) {
        var tries = 0
        var giveUpAt: Long? = null // Only once a call has worked.
        while (true) {
            try {
                call(context, link, me, PATIENCE_MS.getOrElse(tries) { PATIENCE_MS.last() })
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive() // Otherwise [end] has stopped it.
                val now = SystemClock.elapsedRealtime()
                tries++
                when {
                    up.isCompleted -> { // It worked until now.
                        tries = 0
                        giveUpAt = now + COME_BACK_LIMIT_MS
                        up = CompletableDeferred()
                        helloJob?.cancel()
                        keepRecord(null)
                        current.update { it.copy(phase = Phase.RECONNECTING) }
                    }
                    giveUpAt == null -> if (e !is BrokenException || tries == PATIENCE_MS.size) throw e
                    now > giveUpAt || (e is RefusedException && e.why in FINAL_ANSWERS) -> throw e
                    else -> delay(COME_BACK_GAP_MS)
                }
                Log.w(TAG, "Trying a new call", e)
            }
        }
    }

    /** One call, from asking for a pass until it breaks down or [end] cancels it. */
    private suspend fun call(context: Context, link: ClassLink, me: Profile, patience: Long): Unit = coroutineScope {
        // The server gets no name for the person in a class, and a different ID in every class.
        val identity = UUID.nameUUIDFromBytes("${me.id} ${link.code}".toByteArray()).toString()
        val pass = entryPass(context, link.server, link.code, identity)
        val earphones = Earphones.connected(context)
        current.update { it.copy(earphones = earphones, startedWithEarphones = earphones != Earphones.NONE) }
        val newRoom = createRoom(context, earphones, shifts = current.value.role == Role.STUDENT)
        // Without the 0, every scrap of sound from someone who has no key would be tried against 16 more keys.
        newRoom.e2eeOptions = E2EEOptions(BaseKeyProvider(ratchetWindowSize = 0).apply { setSharedKey(link.key) })
        room = newRoom
        applyShift()
        val events = launch { newRoom.events.collect { onEvent(it) } }
        try {
            // With one connection for both ways, the other person's first picture can get here before the phone is
            // set up to unlock it, and a decoder fed scrambled data stays blank. With two, LiveKit waits for the phone.
            newRoom.connect(pass.url, pass.token, ConnectOptions(singlePeerConnection = false))
            check(newRoom.e2eeManager?.enabled == true) { "The call is not encrypted" }
            newRoom.startSending(me, patience)
            check(waitUntil(OPEN_LIMIT_MS) { newRoom.state == Room.State.CONNECTED }) { "nothing comes in" }
            up.complete(Unit)
            onPeopleChanged()
            greet()
            if (current.value.cameraOn) setCamera(true)
            awaitCancellation()
        } finally {
            events.cancel()
            withContext(NonCancellable) { hangUp(newRoom) }
        }
    }

    private suspend fun hangUp(old: Room) {
        if (room === old) room = null
        current.update { it.copy(localVideo = null, remoteVideo = null, otherSinging = false) }
        old.disconnect()
        delay(600) // Give the video views time to let go first.
        old.release()
    }

    /**
     * Opens the way out of this phone: a hello first, then the microphone.
     *
     * LiveKit has to agree each new thing to send with its server. If it is asked for a second one while the request for
     * the first is on its way out, it drops that request and waits for ever for the answer, and nobody hears this phone.
     * So everything goes one at a time here, and the next thing has to wait until WebRTC's statistics show that the
     * server has agreed to the last one.
     */
    private suspend fun Room.startSending(me: Profile, patience: Long) {
        // LiveKit opens the connection by itself. If it hasn't begun to, the hello makes it.
        if (waitUntil(2_000) { sends { it.type == "transport" } }) {
            // Once it has the answer, it knows which addresses to try.
            if (!waitUntil(patience) { sends { it.type == "candidate-pair" } }) throw BrokenException("no answer about the connection")
            val open = waitUntil(OPEN_LIMIT_MS) { sends { it.type == "data-channel" && it.members["state"] == "open" } }
            check(open) { "nothing gets out" }
        }
        publish(hello(me, isReply = false)).getOrThrow()
        localParticipant.startMicrophone()
        // It can't tell how to send the sound before the server has answered that too.
        if (!waitUntil(patience) { sends { it.type == "outbound-rtp" && "codecId" in it.members } }) {
            throw BrokenException("no answer about the microphone")
        }
    }

    /** Whether WebRTC's statistics about everything that goes out of this phone have an entry like this. */
    private suspend fun Room.sends(entry: (RTCStats) -> Boolean): Boolean {
        val report = withContext(Dispatchers.IO) { // Asking for them holds up the thread for a moment.
            suspendCancellableCoroutine<RTCStatsReport> { answer -> getPublisherRTCStats { answer.resume(it) } }
        }
        return report.statsMap.values.any(entry)
    }

    private suspend fun waitUntil(limit: Long, done: suspend () -> Boolean): Boolean = withTimeoutOrNull(limit) {
        while (!done()) delay(50)
        true
    } ?: false

    // LiveKit sets up the encryption while it publishes, which can be a moment after sending starts.
    // So publish silence first and no pictures at all, then let the real thing through.

    private suspend fun LocalParticipant.startMicrophone() {
        val microphone = getOrCreateDefaultAudioTrack()
        microphone.prewarm()
        microphone.enabled = false
        check(publishAudioTrack(microphone)) { "The microphone could not be published" }
        // They may have pressed Mute while the call was connecting.
        if (current.value.micOn) microphone.enabled = true else setMicrophoneEnabled(false)
    }

    private suspend fun LocalParticipant.startCamera(): Boolean {
        val published = getTrackPublication(Track.Source.CAMERA) != null || publishVideoTrack(getOrCreateDefaultVideoTrack())
        return published && setCameraEnabled(true)
    }

    private fun createRoom(context: Context, earphones: Earphones, shifts: Boolean): Room {
        incoming = ShiftProcessor("incoming voice").apply { active = shifts }
        outgoing = ShiftProcessor("outgoing voice").apply { active = shifts }
        return LiveKit.create(
            appContext = context,
            options = RoomOptions(
                // It pauses a camera that nothing shows yet. Pausing makes WebRTC rebuild its receiver, and if
                // the first packets land just then, the picture stays blank for good. See [watchOther] instead.
                adaptiveStream = false,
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

    fun isIn(link: ClassLink): Boolean = current.value.phase != Phase.IDLE && classCode == link.code

    private fun end(message: String?) {
        room = null
        people.clear()
        other = null
        callJob?.cancel()
        up.cancel()
        helloJob?.cancel()
        aloneJob?.cancel()
        aloneJob = null
        recordJob?.cancel()
        recordJob = null
        record = null
        cameraPaused = false
        incoming.active = false
        outgoing.active = false
        stopWatchingEarphones()
        stopWatchingEarphones = {}
        current.value = State(message = message)
        app?.let {
            Store(it).transposed = true // Listening to the original is for now, not for the next class.
            ShiftWidget.refresh(it)
        }
    }

    fun clearMessage() = current.update { it.copy(message = null) }

    // ---- what the other phone does ----

    private fun onEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.ParticipantConnected, is RoomEvent.ParticipantDisconnected -> {
                onPeopleChanged()
                greet()
            }
            // LiveKit mends a short break by itself, and says nothing. This means that it couldn't, and is about to make
            // a new call. That could let a moment of sound out before it is locked, and would leave out a microphone that
            // is muted, so this app makes its own.
            is RoomEvent.Reconnecting -> throw BrokenException("the connection was lost")
            is RoomEvent.Disconnected -> when (event.reason) {
                DisconnectReason.CLIENT_INITIATED -> Unit
                DisconnectReason.DUPLICATE_IDENTITY -> end("You joined this class again from another screen.")
                DisconnectReason.ROOM_DELETED, DisconnectReason.PARTICIPANT_REMOVED -> end(
                    if (current.value.role == Role.TEACHER) {
                        "This class was closed on your class server."
                    } else {
                        "This class was closed. Ask your teacher for a new link."
                    },
                )
                else -> throw BrokenException("the class server ended the call: ${event.reason}")
            }
            is RoomEvent.TrackSubscribed, is RoomEvent.TrackUnsubscribed,
            is RoomEvent.TrackMuted, is RoomEvent.TrackUnmuted,
            -> refreshOther()
            is RoomEvent.ActiveSpeakersChanged -> {
                val singing = event.speakers.any { it.identity != null && it.identity == other }
                current.update { it.copy(otherSinging = singing) }
            }
            // Anyone LiveKit lets in can send a message, but only someone with the class key can encrypt it.
            is RoomEvent.DataReceived -> if (event.topic == TOPIC && event.encryptionType == LivekitModels.Encryption.Type.GCM) {
                onMessage(Participant.Identity(event.participantIdentity), event.data)
            }
            else -> Unit
        }
    }

    /**
     * Names and shrutis go only in encrypted messages. A phone that has just joined can miss one, so
     * keep saying hello until everyone here has answered.
     */
    private fun greet() {
        if (!up.isCompleted) return
        helloJob?.cancel()
        helloJob = scope.launch {
            repeat(HELLO_TRIES) {
                if (allKnown()) return@launch
                sayHello(isReply = false)
                delay(HELLO_GAP_MS)
            }
            current.update { it.copy(unknownHere = !allKnown()) }
        }
    }

    private fun allKnown(): Boolean = room?.remoteParticipants.orEmpty().keys.all(people::containsKey)

    private fun sayHello(isReply: Boolean) {
        send(hello(me ?: return, isReply))
    }

    private fun hello(profile: Profile, isReply: Boolean): JSONObject = JSONObject()
        .put("type", "hello")
        .put("name", profile.name)
        .put("role", current.value.role.name)
        .put("sa", profile.sa.code)
        .put("reply", isReply)

    /** Works out who is who. A class is for one teacher and one student, so anyone else is a visitor. */
    private fun onPeopleChanged() {
        val live = room ?: return
        val role = current.value.role
        people.keys.retainAll(live.remoteParticipants.keys)
        val here = live.remoteParticipants.values.filter { it.identity in people }.sortedWith(byArrival)

        val inMyPlace = here.firstOrNull { people[it.identity]?.role == role }
        if (inMyPlace != null && byArrival.compare(inMyPlace, live.localParticipant) < 0) {
            end(
                if (role == Role.TEACHER) {
                    "This class is already open on another phone. Leave it there first."
                } else {
                    "Someone is already in this class with your link. If it isn't you on another phone, ask your teacher for a new link."
                },
            )
            return
        }

        other = here.firstOrNull { people[it.identity]?.role != role }?.identity
        val person = people[other]
        val visitor = here.firstOrNull { it.identity != other }?.let { people[it.identity] }
        current.update {
            it.copy(
                phase = when {
                    !up.isCompleted -> it.phase // LiveKit has let this phone in, but nobody can hear it yet.
                    person != null -> Phase.IN_CLASS
                    else -> Phase.WAITING
                },
                otherName = person?.name ?: it.otherName,
                otherSa = person?.sa ?: if (role == Role.STUDENT) it.otherSa else null,
                startedAt = when {
                    person == null -> 0
                    it.startedAt == 0L && up.isCompleted -> SystemClock.elapsedRealtime()
                    else -> it.startedAt
                },
                teacherHearsOriginal = person != null && it.teacherHearsOriginal,
                studentGap = if (person == null) null else it.studentGap,
                otherSinging = person != null && it.otherSinging,
                visitor = visitor?.name ?: it.visitor,
                visitorHere = visitor != null,
                unknownHere = it.unknownHere && !allKnown(),
            )
        }
        if (person != null) {
            aloneJob?.cancel()
            aloneJob = null
        } else if (aloneJob == null) {
            aloneJob = scope.launch {
                delay(ALONE_LIMIT_MS)
                end("Left the class because nobody else was there for 10 minutes.")
            }
        }
        keepRecord(person.takeIf { up.isCompleted })
        refreshOther()
        applyShift()
    }

    /** Writes the class into the history for as long as both people are here. */
    private fun keepRecord(person: Person?) {
        if (person == null) {
            recordJob?.cancel()
            recordJob = null
            return
        }
        if (recordJob != null) return
        val history = History.of(app ?: return)
        val now = current.value
        val key = student?.id ?: classCode
        val name = student?.name ?: person.name
        val begun = scope.async(Dispatchers.IO) { history.begin(key, now.role, name, now.mySa, person.sa) }
        record = begun
        recordJob = scope.launch(historyTrouble) {
            val started = begun.await()
            if (started.note.isNotEmpty() && current.value.note.isEmpty()) {
                current.update { it.copy(note = started.note) }
                sendNote()
            }
            withContext(Dispatchers.IO) {
                try {
                    while (true) {
                        history.extend(started.id)
                        delay(RECORD_GAP_MS)
                    }
                } finally {
                    history.extend(started.id)
                }
            }
        }
    }

    /** The teacher's note about what was taught and what to practise. The student's phone gets it straight away. */
    fun writeNote(text: String) {
        keepNote(text)
        sendNote()
    }

    private fun keepNote(text: String) {
        val history = History.of(app ?: return)
        val begun = record ?: return
        val note = text.trim().take(NOTE_LIMIT)
        current.update { it.copy(note = note) }
        scope.launch(Dispatchers.IO + historyTrouble) { history.setNote(begun.await().id, note) }
    }

    private fun sendNote() {
        val now = current.value
        if (now.role == Role.TEACHER) send(JSONObject().put("type", "note").put("text", now.note))
    }

    private fun onMessage(from: Participant.Identity, data: ByteArray) {
        val message = runCatching { JSONObject(String(data, Charsets.UTF_8)) }.getOrNull() ?: return
        val role = current.value.role
        when (message.optString("type")) {
            "hello" -> {
                people[from] = Person(
                    name = message.optString("name").trim().take(40).ifEmpty { "Someone" },
                    role = Role.entries.find { it.name == message.optString("role") } ?: return,
                    sa = Shruti.fromCode(message.optInt("sa", -1)) ?: return,
                )
                if (!message.optBoolean("reply")) sayHello(isReply = true)
                onPeopleChanged()
                if (current.value.note.isNotEmpty()) sendNote()
            }
            "original" -> if (role == Role.STUDENT && from == other) {
                current.update { it.copy(teacherHearsOriginal = message.optBoolean("on")) }
                applyShift()
            }
            "shift" -> if (role == Role.TEACHER && from == other) {
                current.update { it.copy(studentGap = message.optInt("semitones")) }
            }
            "note" -> if (role == Role.STUDENT && from == other) keepNote(message.optString("text"))
        }
    }

    private fun send(message: JSONObject) {
        val ready = up
        scope.launch {
            ready.await()
            room?.publish(message)?.onFailure { Log.w(TAG, "Message not sent", it) }
        }
    }

    @OptIn(Beta::class)
    private suspend fun Room.publish(message: JSONObject): Result<Unit> {
        val encryption = e2eeManager ?: return Result.failure(IllegalStateException("The call is not encrypted"))
        encryption.dataChannelEncryptionEnabled = true // LiveKit leaves messages readable otherwise.
        return localParticipant.publishData(message.toString().toByteArray(Charsets.UTF_8), topic = TOPIC)
    }

    // ---- the shift ----

    /** Each side chooses what it hears. The student's phone shifts both voices, so the teacher's has to tell it. */
    private fun applyShift() {
        val now = current.value
        if (now.role == Role.STUDENT) {
            incoming.semitones = if (now.transposed) now.gap.toDouble() else 0.0
            outgoing.semitones = if (now.teacherHearsOriginal) 0.0 else -now.gap.toDouble()
        }
        if (now.phase == Phase.IN_CLASS) {
            send(
                if (now.role == Role.STUDENT) {
                    JSONObject().put("type", "shift").put("semitones", now.gap)
                } else {
                    JSONObject().put("type", "original").put("on", !now.transposed)
                },
            )
        }
        app?.let(ShiftWidget::refresh)
    }

    /**
     * Goes from the transposed voice to the original, or back. From the widget this also works before a class.
     */
    fun toggleTransposed(context: Context) {
        val store = Store(context)
        app = context.applicationContext
        store.transposed = !store.transposed
        current.update { it.copy(transposed = store.transposed) }
        applyShift()
    }

    fun setOtherOctave(context: Context, on: Boolean) {
        Store(context).otherOctave = on
        current.update { it.copy(otherOctave = on) }
        applyShift()
    }

    // ---- microphone, camera, earphones ----

    fun toggleMic() {
        val on = !current.value.micOn
        current.update { it.copy(micOn = on) }
        // While the call is still connecting there is nothing to switch yet, and startMicrophone follows micOn.
        val live = room?.localParticipant ?: return
        if (live.getTrackPublication(Track.Source.MICROPHONE) == null) return
        scope.launch { live.setMicrophoneEnabled(on) }
    }

    /** Call only with the camera permission granted. */
    fun toggleCamera() = setCamera(!current.value.cameraOn)

    private fun setCamera(on: Boolean) {
        if (current.value.phase == Phase.IDLE) return
        val ready = up
        current.update { it.copy(cameraOn = on, localVideo = null) }
        scope.launch {
            ready.await()
            val live = room ?: return@launch
            // One change at a time, so that switching off is never overtaken by a slow switch on.
            val worked = cameraChange.withLock {
                runCatching {
                    if (on) live.localParticipant.startCamera() else live.localParticipant.setCameraEnabled(false)
                }.getOrDefault(false)
            }
            val track = if (on && worked) {
                live.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track as? VideoTrack
            } else {
                null
            }
            current.update { if (it.phase == Phase.IDLE) it else it.copy(cameraOn = track != null, localVideo = track) }
        }
    }

    /** The app has left the screen. The sound carries on, but both pictures stop. */
    fun screenHidden() {
        onScreen = false
        watchOther()
        // Android stops the camera in the background, so switch it off cleanly.
        if (!current.value.cameraOn) return
        cameraPaused = true
        setCamera(false)
    }

    fun screenShown() {
        onScreen = true
        watchOther()
        if (!cameraPaused) return
        cameraPaused = false
        setCamera(true)
    }

    /** A camera uses far more data than the sound, so only receive one that is there to be seen. */
    private fun watchOther() {
        room?.remoteParticipants.orEmpty().forEach { (id, person) ->
            val camera = person.getTrackPublication(Track.Source.CAMERA) as? RemoteTrackPublication ?: return@forEach
            val wanted = onScreen && (other == null || other == id)
            if (camera.isDesired != wanted) camera.setSubscribed(wanted)
        }
    }

    /** Whether the other person's camera and microphone are on. */
    private fun refreshOther() {
        watchOther()
        val person = other?.let { room?.remoteParticipants?.get(it) }
        val camera = person?.getTrackPublication(Track.Source.CAMERA)?.takeIf { !it.muted }
        val microphone = person?.getTrackPublication(Track.Source.MICROPHONE)
        current.update { it.copy(remoteVideo = camera?.track as? VideoTrack, otherMuted = microphone?.muted == true) }
    }

    fun prepareVideoView(view: TextureViewRenderer) {
        room?.initVideoRenderer(view)
    }
}
