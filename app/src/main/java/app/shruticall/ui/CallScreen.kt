package app.shruticall.ui

import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.shruticall.R
import app.shruticall.audio.Earphones
import app.shruticall.call.CallManager
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.signed
import kotlinx.coroutines.delay

@Composable
fun CallScreen(state: CallManager.State, onToggleCamera: () -> Unit) {
    KeepScreenOnWithLightIcons()
    Box(Modifier.fillMaxSize().background(Stage.Background)) {
        state.remoteVideo?.let { VideoView(it, mirror = false, modifier = Modifier.fillMaxSize()) }
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Title(state, Modifier.weight(1f))
                state.localVideo?.let {
                    VideoView(it, mirror = true, modifier = Modifier.size(96.dp, 128.dp).clip(RoundedCornerShape(12.dp)))
                }
            }
            // This part scrolls when space is short, so that Mute and Leave are always in reach.
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VisitorWarning(state)
                EchoWarning(state)
                ShiftPanel(state)
            }
            Spacer(Modifier.height(24.dp))
            Controls(state, onToggleCamera)
        }
    }
}

@Composable
private fun Title(state: CallManager.State, modifier: Modifier) {
    Column(modifier.overVideo(state).padding(4.dp)) {
        Text(
            state.otherName ?: "Your class",
            color = Stage.Text,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val status = when (state.phase) {
            CallManager.Phase.CONNECTING -> "Connecting"
            CallManager.Phase.WAITING -> if (state.role == Role.TEACHER) "Waiting for your student" else "Waiting for your teacher"
            CallManager.Phase.RECONNECTING -> "Reconnecting"
            else -> classTime(state.startedAt)
        }
        Text(status, color = Stage.Quiet, style = MaterialTheme.typography.bodyLarge)
        Text("End-to-end encrypted", color = Stage.Quiet, style = MaterialTheme.typography.bodyMedium)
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

/** A class is for two people, so they should know straight away about anyone else. */
@Composable
private fun VisitorWarning(state: CallManager.State) {
    val teaching = state.role == Role.TEACHER
    when {
        state.visitorHere -> Warning(
            "${state.visitor} is also in this class and can hear you. If you don't know them, " +
                if (teaching) "leave and make a new link for your student." else "leave and tell your teacher.",
            color = Stage.Leave,
        )
        state.visitor != null -> Warning(
            "${state.visitor} opened this class link too. " +
                if (teaching) "To keep them out, make a new link for your student after class." else "Ask your teacher for a new one to keep them out.",
        )
        state.lockedOut -> Warning(
            "Someone is connected without the class link, so they can't hear or see you." +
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
private fun Warning(text: String, color: Color = Stage.Card) {
    Surface(color = color, contentColor = Stage.Text, shape = RoundedCornerShape(12.dp)) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The heart of the screen: whose Sa is where, and the one switch that matters. */
@Composable
private fun ShiftPanel(state: CallManager.State) {
    val context = LocalView.current.context
    Surface(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        color = Stage.Card,
        contentColor = Stage.Text,
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.role == Role.STUDENT) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SaBadge("Teacher", state.otherSa)
                    Text(
                        if (state.shiftOn) signed(state.gap) else "Off",
                        Modifier.weight(1f),
                        color = if (state.shiftOn) Stage.Brass else Stage.Quiet,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    SaBadge("You", state.mySa)
                }
                SwitchRow("Shift to my shruti", state.shiftOn) { CallManager.setShift(context, it) }
                val other = state.copy(otherOctave = !state.otherOctave).gap
                // With the same Sa on both sides there is nothing to choose.
                if (state.shiftOn && (state.gap != 0 || state.otherOctave)) {
                    TextButton(
                        onClick = { CallManager.setOtherOctave(context, !state.otherOctave) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            "Use the ${if (other > state.gap) "higher" else "lower"} octave (${signed(other)})",
                            color = Stage.Text,
                        )
                    }
                }
                if (state.originalWanted) {
                    Text("Your teacher is listening to your real voice.", color = Stage.Quiet)
                }
                if (state.note.isNotEmpty()) ClassNote("From your teacher", state.note)
            } else {
                val sa = state.otherSa
                Text(
                    when {
                        sa == null -> "Your student's shruti shows here when they join."
                        state.originalWanted -> "You're hearing their real voice, in ${sa.name}."
                        state.studentShift == 0 -> "They sing in ${sa.name}. The shift is off on their phone."
                        else -> "They sing in ${sa.name}. You hear them in ${state.mySa.name}."
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                SwitchRow("Hear their real voice", state.originalWanted, enabled = sa != null) { CallManager.askForOriginal(it) }
                if (state.note.isNotEmpty()) ClassNote("Your note", state.note)
                if (state.phase == CallManager.Phase.IN_CLASS) {
                    var writing by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { writing = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (state.note.isEmpty()) "Write a class note" else "Change the note", color = Stage.Text)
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
            }
        }
    }
}

@Composable
private fun ClassNote(label: String, note: String) {
    Column {
        Text(label, color = Stage.Quiet, style = MaterialTheme.typography.bodyMedium)
        Text(note, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SaBadge(label: String, sa: Shruti?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Stage.Quiet, style = MaterialTheme.typography.bodyMedium)
        Text(sa?.name ?: "–", fontSize = 34.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(
            checked = on,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Stage.Background, checkedTrackColor = Stage.Brass),
        )
    }
}

@Composable
private fun Controls(state: CallManager.State, onToggleCamera: () -> Unit) {
    Row(Modifier.overVideo(state).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        RoundButton(
            icon = if (state.micOn) R.drawable.ic_mic else R.drawable.ic_mic_off,
            label = if (state.micOn) "Mute" else "Unmute",
            color = if (state.micOn) Stage.Button else Stage.Text,
            tint = if (state.micOn) Stage.Text else Stage.Background,
            onClick = { CallManager.toggleMic() },
        )
        RoundButton(
            icon = if (state.cameraOn) R.drawable.ic_videocam else R.drawable.ic_videocam_off,
            label = if (state.cameraOn) "Camera off" else "Camera on",
            color = Stage.Button,
            tint = Stage.Text,
            onClick = onToggleCamera,
        )
        RoundButton(
            icon = R.drawable.ic_call_end,
            label = "Leave",
            color = Stage.Leave,
            tint = Color.White,
            onClick = { CallManager.leave() },
        )
    }
}

/** Keeps light text readable when the other person's camera fills the screen. */
private fun Modifier.overVideo(state: CallManager.State): Modifier =
    if (state.remoteVideo == null) this else background(Stage.Card, RoundedCornerShape(16.dp)).padding(horizontal = 8.dp, vertical = 4.dp)

@Composable
private fun RoundButton(@DrawableRes icon: Int, label: String, color: Color, tint: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(onClick = onClick, shape = CircleShape, color = color) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.padding(18.dp).size(28.dp), tint = tint)
        }
        Text(label, color = Stage.Quiet, fontSize = 12.sp)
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
