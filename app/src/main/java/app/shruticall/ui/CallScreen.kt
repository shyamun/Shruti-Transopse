package app.shruticall.ui

import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.shruticall.R
import app.shruticall.audio.Earphones
import app.shruticall.call.CallManager
import app.shruticall.data.Role
import app.shruticall.data.signed
import kotlinx.coroutines.delay

/** The other person fills the screen. Below them sit the shift, which is what the app is for, and the call buttons. */
@Composable
fun CallScreen(state: CallManager.State, onToggleCamera: () -> Unit) {
    KeepScreenOnWithLightIcons()
    ShrutiTheme(dark = true) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Picture(state, Modifier.weight(1f).fillMaxHeight().padding(vertical = 12.dp))
                        Column(Modifier.width(360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            TopLine(state)
                            Cards(state, Modifier.weight(1f))
                            OriginalWarning(state)
                            Controls(state, onToggleCamera)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        TopLine(state)
                        Picture(state, Modifier.weight(1f).fillMaxWidth())
                        Cards(state, Modifier.heightIn(max = this@BoxWithConstraints.maxHeight / 2))
                        OriginalWarning(state)
                        Controls(state, onToggleCamera)
                    }
                }
            }
        }
    }
}

// ---- who and how long ----

@Composable
private fun TopLine(state: CallManager.State) {
    var explaining by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(state.otherName ?: "Your class", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Note(
                when (state.phase) {
                    CallManager.Phase.CONNECTING -> "Connecting"
                    CallManager.Phase.WAITING -> if (state.role == Role.TEACHER) "Waiting for your student" else "Waiting for your teacher"
                    CallManager.Phase.RECONNECTING -> "Reconnecting"
                    else -> classTime(state.startedAt)
                },
            )
        }
        Surface(onClick = { explaining = true }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                Text("Private", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (explaining) {
        Sheet(onClose = { explaining = false }) {
            SheetTitle("Only your two phones can open this class")
            Text("Sound, video and notes are locked on one phone and unlocked on the other. The server in between can't hear, see or read them.")
            Text("The key is inside the class link, so anyone who has the link can join. Keep it between the two of you.")
        }
    }
}

@Composable
private fun classTime(startedAt: Long): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val seconds = ((now - startedAt) / 1000).coerceAtLeast(0)
    val hours = seconds / 3600
    val rest = "%02d:%02d".format((seconds / 60) % 60, seconds % 60)
    return if (hours > 0) "$hours:$rest" else rest
}

// ---- the other person ----

@Composable
private fun Picture(state: CallManager.State, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val outline by animateColorAsState(if (state.otherSinging) colors.primary else Color.Transparent, label = "singing")
    val shape = RoundedCornerShape(28.dp)
    Box(modifier.clip(shape).background(colors.surfaceContainerHigh).border(3.dp, outline, shape), contentAlignment = Alignment.Center) {
        val video = state.remoteVideo
        if (video != null) {
            VideoView(video, mirror = false, modifier = Modifier.fillMaxSize())
        } else {
            if (state.phase != CallManager.Phase.IN_CLASS) Ripples()
            Avatar(state.otherName ?: "?", 112.dp)
        }
        if (state.otherMuted) {
            Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), shape = CircleShape, color = colors.surfaceContainer) {
                Icon(
                    painterResource(R.drawable.ic_mic_off),
                    contentDescription = "Their microphone is off",
                    modifier = Modifier.padding(8.dp).size(20.dp),
                )
            }
        }
        state.localVideo?.let {
            VideoView(
                it,
                mirror = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(96.dp, 128.dp).clip(RoundedCornerShape(16.dp)),
            )
        }
    }
}

/** Rings that spread from the picture for as long as the other person isn't here. */
@Composable
private fun Ripples() {
    val color = MaterialTheme.colorScheme.primary
    val spread by rememberInfiniteTransition(label = "waiting").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "spread",
    )
    Canvas(Modifier.size(224.dp)) {
        val smallest = 56.dp.toPx()
        for (ring in 0..1) {
            val at = (spread + ring / 2f) % 1f
            drawCircle(color.copy(alpha = 0.28f * (1 - at)), radius = smallest + (size.minDimension / 2 - smallest) * at)
        }
    }
}

// ---- warnings, the shift and the note ----

@Composable
private fun Cards(state: CallManager.State, modifier: Modifier) {
    // This part scrolls when space is short, so that Mute and Leave are always in reach.
    Column(
        modifier.fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
    ) {
        VisitorWarning(state)
        EchoWarning(state)
        if (state.role == Role.STUDENT) StudentCard(state) else TeacherCard(state)
    }
}

/** A class is for two people, so they should know straight away about anyone else. */
@Composable
private fun VisitorWarning(state: CallManager.State) {
    val teaching = state.role == Role.TEACHER
    when {
        state.visitorHere -> Warning(
            "${state.visitor} is also in this class and can hear you. If you don't know them, " +
                if (teaching) "leave and make a new link for your student." else "leave and tell your teacher.",
            urgent = true,
        )
        state.visitor != null -> Warning(
            "${state.visitor} opened this class link too. " +
                if (teaching) "To keep them out, make a new link for your student after class." else "Ask your teacher for a new one to keep them out.",
        )
        state.unknownHere -> Warning(
            "Someone else is connected but hasn't given a name. Without the class link they can't hear or see you." +
                if (state.phase == CallManager.Phase.WAITING) " If it's your ${if (teaching) "student" else "teacher"}, ask them to open the newest link again." else "",
        )
    }
}

@Composable
private fun EchoWarning(state: CallManager.State) {
    if (!state.startedWithEarphones || state.earphones != Earphones.NONE) return
    Warning("Earphones came out, so the other person may hear an echo. Plug them back in, or leave and join again.")
}

@Composable
private fun Warning(text: String, urgent: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = if (urgent) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (urgent) colors.onErrorContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = if (urgent) colors.onErrorContainer else Meaning.Shift)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StudentCard(state: CallManager.State) {
    val context = LocalContext.current
    val teacher = state.otherName ?: "your teacher"
    Panel {
        ShiftPicture(state.otherName ?: "Teacher", state.otherSa, state.mySa, Role.TEACHER, state.shift, state.transposed)
        if (state.transposed) Text("You hear $teacher in ${state.mySa.name}")
        // With the same Sa on both sides there is nothing to choose.
        if (state.transposed && (state.gap != 0 || state.otherOctave)) {
            val other = state.copy(otherOctave = !state.otherOctave).gap
            FilledTonalButton(onClick = { CallManager.setOtherOctave(context, !state.otherOctave) }) {
                Text("Try the ${if (other > state.gap) "higher" else "lower"} octave (${signed(other)})")
            }
        }
        if (state.teacherHearsOriginal) Note("$teacher is listening to your original voice.")
        if (state.note.isNotEmpty()) ClassNote("From your teacher", state.note)
    }
}

@Composable
private fun TeacherCard(state: CallManager.State) {
    val context = LocalContext.current
    val student = state.otherName ?: "Your student"
    val sa = state.otherSa
    if (sa == null) {
        Panel {
            PanelTitle("Is $student on the way?")
            Note("The class starts as soon as they join. Send the link again if they can't find it.")
            state.link?.let { link ->
                FilledTonalButton(onClick = { shareClass(context, link) }) {
                    Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Send class link", Modifier.padding(start = 8.dp))
                }
            }
        }
        return
    }
    var writing by rememberSaveable { mutableStateOf(false) }
    Panel {
        ShiftPicture(student, sa, state.mySa, Role.STUDENT, state.shift, state.transposed)
        if (state.transposed) Text("You hear $student in ${state.mySa.name}")
        if (state.note.isNotEmpty()) ClassNote("Your note", state.note)
        TextButton(onClick = { writing = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Icon(painterResource(R.drawable.ic_edit_note), contentDescription = null)
            Text(if (state.note.isEmpty()) "Write a class note" else "Change the note", Modifier.padding(start = 8.dp))
        }
    }
    if (writing) {
        NoteDialog(
            current = state.note,
            hint = "Your student sees it straight away, and it stays in both class histories.",
            onSave = CallManager::writeNote,
            onClose = { writing = false },
        )
    }
}

@Composable
private fun ClassNote(label: String, note: String) {
    Column {
        Note(label)
        Text(note, style = MaterialTheme.typography.bodyLarge)
    }
}

// ---- the call buttons ----

/** Stays in view right above the button that switches it off, however much there is in the cards. */
@Composable
private fun OriginalWarning(state: CallManager.State) {
    if (state.transposed) return
    val sa = state.otherSa
    Surface(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(24.dp),
        color = Meaning.Shift,
        contentColor = Meaning.OnShift,
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null)
            Column {
                Text("You're listening to the original", style = MaterialTheme.typography.titleMedium)
                if (sa != null) Text("Their Sa is on ${sa.name}. Yours is on ${state.mySa.name}.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Controls(state: CallManager.State, onToggleCamera: () -> Unit) {
    val context = LocalContext.current
    Surface(Modifier.padding(bottom = 12.dp), shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CallButton(
                icon = if (state.micOn) R.drawable.ic_mic else R.drawable.ic_mic_off,
                name = "Mic",
                action = if (state.micOn) "Mute" else "Unmute",
                on = state.micOn,
                onClick = { CallManager.toggleMic() },
            )
            CallButton(
                icon = if (state.cameraOn) R.drawable.ic_videocam else R.drawable.ic_videocam_off,
                name = "Camera",
                action = if (state.cameraOn) "Turn camera off" else "Turn camera on",
                on = state.cameraOn,
                onClick = onToggleCamera,
            )
            CallButton(
                icon = if (state.transposed) R.drawable.ic_piano else R.drawable.ic_piano_off,
                name = if (state.transposed) "Transposed" else "Original",
                action = if (state.transposed) "Hear the original" else "Hear it transposed",
                on = state.transposed,
                onClick = { CallManager.toggleTransposed(context) },
            )
            Named("Leave") {
                Surface(onClick = { CallManager.leave() }, shape = CircleShape, color = Meaning.Leave, contentColor = Color.White) {
                    Box(Modifier.size(72.dp, 56.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_call_end), contentDescription = "Leave", modifier = Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

/** Grey while it is on, pink with a line through it while it is off. */
@Composable
private fun CallButton(@DrawableRes icon: Int, name: String, action: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Named(name) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = if (on) colors.surfaceContainerHighest else colors.onErrorContainer,
            contentColor = if (on) colors.onSurface else colors.errorContainer,
        ) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = action, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** A button with its name below it. */
@Composable
private fun Named(name: String, button: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        button()
        // Four names have to fit side by side, so they don't grow without end with the phone's text size.
        val size = with(LocalDensity.current) { (12 * fontScale.coerceAtMost(1.2f)).dp.toSp() }
        // Screen readers say what the button does instead.
        Text(name, Modifier.clearAndSetSemantics { }, fontSize = size, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun KeepScreenOnWithLightIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val bars = WindowCompat.getInsetsController(window, view)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            bars.isAppearanceLightStatusBars = before
            bars.isAppearanceLightNavigationBars = before
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
