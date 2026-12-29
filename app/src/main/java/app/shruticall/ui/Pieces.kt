package app.shruticall.ui

import android.content.Context
import android.content.Intent
import android.icu.text.BreakIterator
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shruticall.R
import app.shruticall.audio.Earphones
import app.shruticall.call.CallManager
import app.shruticall.data.ClassTimes
import java.time.ZoneId
import androidx.compose.ui.semantics.Role as SemanticsRole

// ---- blocks and rows ----

/** A soft block for one topic. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun PanelTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The top of a page: its name, the way back if there is one, and whatever else belongs there. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
            }
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        end()
    }
}

/** Rows that belong together sit close, and only the outer corners of the group are fully round. */
fun groupShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 24.dp else 6.dp
    val bottom = if (index == count - 1) 24.dp else 6.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The gap between the rows of a group. */
val GroupGap = 3.dp

@Composable
fun Entry(
    title: String,
    detail: String?,
    shape: Shape,
    onClick: () -> Unit,
    start: @Composable (() -> Unit)? = null,
    end: @Composable (() -> Unit)? = null,
) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            start?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Note(detail)
            }
            end?.invoke()
        }
    }
}

/** One thing to do, in a sheet. */
@Composable
fun Action(@DrawableRes icon: Int, label: String, detail: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Color.Transparent, contentColor = color) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null)
            Column {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                if (detail != null) Note(detail)
            }
        }
    }
}

/** The main thing to do on a page. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

// ---- people ----

private val AVATARS = listOf(
    Color(0xFF1A73E8) to Color.White,
    Color(0xFF188038) to Color.White,
    Color(0xFFFBBC04) to Color(0xFF202124),
    Color(0xFFD93025) to Color.White,
)

/** Someone's first letter on a colour that stays theirs. */
@Composable
fun Avatar(name: String, size: Dp, modifier: Modifier = Modifier) {
    val (fill, ink) = AVATARS[Math.floorMod(name.hashCode(), AVATARS.size)]
    Box(modifier.size(size).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
        val letterSize = with(LocalDensity.current) { (size * 0.46f).toSp() }
        // The full name is always close by, so a screen reader can skip this.
        Text(firstLetter(name), Modifier.clearAndSetSemantics { }, color = ink, fontSize = letterSize, fontWeight = FontWeight.Medium)
    }
}

/** What a reader sees as the first letter. In ಲಕ್ಷ್ಮಿ or शिव that can be several characters. */
private fun firstLetter(name: String): String {
    val text = name.trim()
    val letters = BreakIterator.getCharacterInstance().apply { setText(text) }
    val end = letters.next()
    return if (end == BreakIterator.DONE) "?" else text.substring(0, end).uppercase()
}

// ---- sheets and dialogs ----

/** Slides up from the bottom with a few things to do or read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
fun SheetTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall)
}

/** Asks before doing something that can't be undone. */
@Composable
fun Confirm(title: String, text: String, action: String, onConfirm: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onClose()
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** What was taught, and what to practise. */
@Composable
fun NoteDialog(current: String, hint: String?, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Class note") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(CallManager.NOTE_LIMIT) },
                label = { Text("What to practise") },
                supportingText = hint?.let { { Text(it) } },
                minLines = 3,
                maxLines = 8,
                shape = RoundedCornerShape(16.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(text.trim())
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

fun shareText(context: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, title))
}

@Composable
fun rememberClassTimes(): ClassTimes {
    val context = LocalContext.current
    return remember { ClassTimes(ZoneId.systemDefault(), clock24 = DateFormat.is24HourFormat(context)) }
}

// ---- choices and hints ----

/** Two choices side by side. The picked one turns into a pill. */
@Composable
fun TwoWay(first: String, second: String, secondPicked: Boolean, onPick: (second: Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(GroupGap)) {
        listOf(first to false, second to true).forEach { (label, isSecond) ->
            val picked = isSecond == secondPicked
            val inner by animateDpAsState(if (picked) 24.dp else 8.dp, label = "corner")
            val shape = if (isSecond) {
                RoundedCornerShape(topStart = inner, bottomStart = inner, topEnd = 24.dp, bottomEnd = 24.dp)
            } else {
                RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = inner, bottomEnd = inner)
            }
            Box(
                Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (picked) colors.primary else colors.surfaceContainerHighest)
                    .selectable(selected = picked, role = SemanticsRole.RadioButton, onClick = { onPick(isSecond) })
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (picked) colors.onPrimary else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Says whether the phone is ready for singing, and follows earphones as they go in and out. */
@Composable
fun EarphonesHint() {
    val context = LocalContext.current
    var earphones by remember { mutableStateOf(Earphones.connected(context)) }
    DisposableEffect(context) {
        val stop = Earphones.watch(context) { earphones = it }
        onDispose { stop() }
    }
    val ready = earphones == Earphones.WIRED
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = if (ready) colors.tertiaryContainer else colors.surfaceContainer,
        contentColor = if (ready) colors.onTertiaryContainer else colors.onSurfaceVariant,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(if (ready) R.drawable.ic_check else R.drawable.ic_headphones), contentDescription = null)
            Text(
                when (earphones) {
                    Earphones.WIRED -> "Your earphones are in, so you're ready to sing."
                    Earphones.BLUETOOTH -> "Bluetooth makes singing sound like a phone call. Wired earphones are better for class."
                    Earphones.NONE -> "Plug in wired earphones before class for the best sound."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
