package app.shruticall.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.shruticall.data.ClassRecord
import app.shruticall.data.ClassTimes
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.Student
import app.shruticall.data.exactText
import app.shruticall.data.roundedText
import app.shruticall.data.totalText

/**
 * Past classes. A teacher goes through them by student or by date, and a student just sees their own.
 * Lists round the length to half hours. Tapping a class shows everything exactly.
 */
@Composable
fun ClassesScreen(
    role: Role,
    students: List<Student>,
    classes: List<ClassRecord>,
    onNote: (ClassRecord, String) -> Unit,
    onDelete: (ClassRecord) -> Unit,
) {
    var byDate by rememberSaveable { mutableStateOf(false) }
    var openStudent by rememberSaveable { mutableStateOf<String?>(null) }
    var openClass by rememberSaveable { mutableStateOf<Long?>(null) }
    // Kept here, so that going back from a class returns to the same place in the list.
    val mainList = rememberLazyListState()
    val studentList = rememberSaveable(openStudent, saver = LazyListState.Saver) { LazyListState() }
    val times = rememberClassTimes()
    val teaching = role == Role.TEACHER
    val shown = classes.find { it.id == openClass }

    // Students who were removed from the home screen still have their past classes here.
    val names = students.associate { it.id to it.name } +
        classes.filter { past -> students.none { it.id == past.key } }.associate { it.key to it.name }
    val student = names[openStudent]

    when {
        shown != null -> ClassDetails(shown, teaching, times, onNote, onDelete, onBack = { openClass = null })
        student != null -> Page(student, onBack = { openStudent = null }, studentList) {
            classList("$student's music classes", classes.filter { it.key == openStudent }, times, teaching, withNames = false) { openClass = it }
        }
        else -> Page("Classes", onBack = null, mainList) {
            if (teaching) item { TwoWay("Students", "Classes", secondPicked = byDate, onPick = { byDate = it }) }
            if (teaching && !byDate) {
                if (names.isEmpty()) item { Note("Your students show up here once you add them on the Home tab.") }
                items(names.toList(), key = { (id, _) -> id }) { (id, name) ->
                    val theirs = classes.filter { it.key == id }
                    val summary = if (theirs.isEmpty()) "No classes yet" else "${totalText(theirs)}. Last on ${times.day(theirs.first())}"
                    Entry(name, summary, end = null) { openStudent = id }
                }
            } else {
                classList("All my music classes", classes, times, teaching, withNames = true) { openClass = it }
            }
        }
    }
}

@Composable
private fun Page(title: String, onBack: (() -> Unit)?, state: LazyListState, content: LazyListScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        state,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                if (onBack != null) OutlinedButton(onClick = onBack) { Text("Back") }
            }
        }
        content()
    }
}

/** Classes under their months, newest first. Only a teacher gets totals to share. */
private fun LazyListScope.classList(
    title: String,
    classes: List<ClassRecord>,
    times: ClassTimes,
    teaching: Boolean,
    withNames: Boolean,
    onOpen: (Long) -> Unit,
) {
    if (classes.isEmpty()) item { Note("No classes yet. Each one is added here by itself.") }
    times.byMonth(classes).forEach { (month, inMonth) ->
        item(key = month.toString()) {
            val context = LocalContext.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PanelTitle(times.name(month))
                    if (teaching) Note(totalText(inMonth))
                }
                if (teaching) {
                    TextButton(onClick = {
                        shareText(context, times.message(title, month, inMonth, withNames), "Share ${times.name(month)}")
                    }) { Text("Share") }
                }
            }
        }
        items(inMonth, key = { it.id }) {
            val detail = if (withNames) "${times.start(it)}, ${it.name}" else times.start(it)
            Entry(times.day(it), detail, end = roundedText(it.length)) { onOpen(it.id) }
        }
    }
}

@Composable
private fun Entry(title: String, detail: String, end: String?, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                PanelTitle(title)
                Note(detail)
            }
            if (end != null) {
                Text(end, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Everything about one class. A teacher can also add a note, share it or delete it. */
@Composable
private fun ClassDetails(
    record: ClassRecord,
    teaching: Boolean,
    times: ClassTimes,
    onNote: (ClassRecord, String) -> Unit,
    onDelete: (ClassRecord) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var writing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Page(times.fullDay(record), onBack, rememberLazyListState()) {
        item {
            Panel {
                Detail(if (teaching) "Student" else "Teacher", record.name)
                Detail("Started", times.start(record))
                Detail("Ended", times.end(record))
                Detail("Duration", exactText(record.length))
                Detail("Teacher's Sa", inFull(if (teaching) record.mySa else record.otherSa))
                Detail("Student's Sa", inFull(if (teaching) record.otherSa else record.mySa))
            }
        }
        if (record.note.isNotEmpty()) {
            item {
                Panel {
                    PanelTitle("Class note")
                    Text(record.note)
                }
            }
        }
        if (teaching) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { writing = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(if (record.note.isEmpty()) "Add a note" else "Change note")
                    }
                    OutlinedButton(
                        onClick = { shareText(context, times.message(record), "Share this class") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("Share") }
                }
                TextButton(onClick = { deleting = true }) { Text("Delete this class") }
            }
        }
    }
    if (writing) {
        NoteDialog(record.note, hint = null, onSave = { onNote(record, it) }, onClose = { writing = false })
    }
    if (deleting) {
        Confirm(
            title = "Delete this class?",
            text = "It goes from your history for good. ${record.name}'s phone keeps its own copy.",
            action = "Delete",
            onConfirm = { onDelete(record) },
            onClose = { deleting = false },
        )
    }
}

private fun inFull(sa: Shruti): String = "${sa.name} (${sa.kattai} kattai)"

@Composable
private fun Detail(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1.5f), fontWeight = FontWeight.SemiBold)
    }
}
