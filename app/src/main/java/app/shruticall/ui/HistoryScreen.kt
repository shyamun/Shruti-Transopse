package app.shruticall.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.shruticall.data.ClassRecord
import app.shruticall.data.ClassTimes
import app.shruticall.data.Role
import app.shruticall.data.Student
import app.shruticall.data.totalText

/** Past classes by month, newest first. With no [student] a teacher sees everyone's. */
@Composable
fun HistoryScreen(
    student: Student?,
    role: Role,
    classes: List<ClassRecord>,
    onNote: (ClassRecord, String) -> Unit,
    onDelete: (ClassRecord) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val times = rememberClassTimes()
    val title = when {
        student != null -> "${student.name}'s music classes"
        role == Role.TEACHER -> "All my classes"
        else -> "My music classes"
    }
    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onBack) { Text("Back") }
            }
        }
        if (classes.isEmpty()) item { Note("Classes show up here after they happen.") }
        times.byMonth(classes).forEach { (month, inMonth) ->
            item(key = month.toString()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        PanelTitle(times.name(month))
                        Note(totalText(inMonth))
                    }
                    TextButton(onClick = {
                        shareText(context, times.message(title, month, inMonth, withNames = student == null), "Share ${times.name(month)}")
                    }) { Text("Share month") }
                }
            }
            items(inMonth, key = { it.id }) { ClassCard(it, times, withName = student == null, onNote, onDelete) }
        }
    }
}

@Composable
private fun ClassCard(
    record: ClassRecord,
    times: ClassTimes,
    withName: Boolean,
    onNote: (ClassRecord, String) -> Unit,
    onDelete: (ClassRecord) -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PanelTitle(if (withName) "${times.day(record)}, ${record.name}" else times.day(record))
                Text(times.span(record))
                Note("You in ${record.mySa.name}, ${record.name} in ${record.otherSa.name}")
            }
            Box {
                TextButton(onClick = { menu = true }) { Text("More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (record.note.isEmpty()) "Add a note" else "Change the note") }, onClick = {
                        menu = false
                        writing = true
                    })
                    DropdownMenuItem(text = { Text("Share") }, onClick = {
                        menu = false
                        shareText(context, times.message(record), "Share this class")
                    })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = {
                        menu = false
                        deleting = true
                    })
                }
            }
        }
        if (record.note.isNotEmpty()) Text(record.note)
    }
    if (writing) {
        NoteDialog(record.note, hint = null, onSave = { onNote(record, it) }, onClose = { writing = false })
    }
    if (deleting) {
        Confirm(
            title = "Delete this class?",
            text = "${times.day(record)}, ${times.span(record)}. It goes from this phone only.",
            action = "Delete",
            onConfirm = { onDelete(record) },
            onClose = { deleting = false },
        )
    }
}
