package app.shruticall.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.shruticall.R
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
    openStudent: String?,
    onOpenStudent: (id: String?) -> Unit,
    onNote: (ClassRecord, String) -> Unit,
    onDelete: (ClassRecord) -> Unit,
) {
    var byDate by rememberSaveable { mutableStateOf(false) }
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
        student != null -> Page(student, onBack = { onOpenStudent(null) }, studentList) {
            classList("$student's music classes", classes.filter { it.key == openStudent }, times, teaching, withNames = false) { openClass = it }
        }
        else -> Page("Classes", onBack = null, mainList) {
            if (teaching) {
                item { Column(Modifier.padding(bottom = 16.dp)) { TwoWay("Students", "All classes", secondPicked = byDate, onPick = { byDate = it }) } }
            }
            if (teaching && !byDate) {
                if (names.isEmpty()) item { Empty("Your students show up here once you add them on the Home tab.") }
                itemsIndexed(names.toList(), key = { _, (id, _) -> id }) { i, (id, name) ->
                    val theirs = classes.filter { it.key == id }
                    Entry(
                        title = name,
                        detail = if (theirs.isEmpty()) "No classes yet" else "${totalText(theirs)}. Last on ${times.day(theirs.first())}",
                        shape = groupShape(i, names.size),
                        onClick = { onOpenStudent(id) },
                        start = { Avatar(name, 44.dp) },
                    )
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(GroupGap),
    ) {
        item { TopBar(title, onBack) }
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
    if (classes.isEmpty()) item { Empty("No classes yet. Each one is added here by itself.") }
    times.byMonth(classes).forEach { (month, inMonth) ->
        item(key = month.toString()) {
            val context = LocalContext.current
            Row(Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PanelTitle(times.name(month))
                    if (teaching) Note(totalText(inMonth))
                }
                if (teaching) {
                    IconButton(onClick = {
                        shareText(context, times.message(title, month, inMonth, withNames), "Share ${times.name(month)}")
                    }) { Icon(painterResource(R.drawable.ic_share), contentDescription = "Share ${times.name(month)}") }
                }
            }
        }
        itemsIndexed(inMonth, key = { _, record -> record.id }) { i, record ->
            Entry(
                title = times.day(record),
                detail = if (withNames) "${times.start(record)}, ${record.name}" else times.start(record),
                shape = groupShape(i, inMonth.size),
                onClick = { onOpen(record.id) },
                start = if (withNames) ({ Avatar(record.name, 44.dp) }) else null,
                end = { Text(roundedText(record.length), Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelLarge) },
            )
        }
    }
}

@Composable
private fun Empty(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 64.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_event_note),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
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

    Page("Class details", onBack, rememberLazyListState()) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Avatar(record.name, 56.dp)
                        Column {
                            Text(record.name, style = MaterialTheme.typography.titleLarge)
                            Note(times.fullDay(record))
                        }
                    }
                }
                Panel {
                    Detail(R.drawable.ic_schedule, "Time", "${times.start(record)} to ${times.end(record)}")
                    Detail(R.drawable.ic_timer, "Duration", exactText(record.length))
                    Detail(R.drawable.ic_school, "Teacher's Sa", inFull(if (teaching) record.mySa else record.otherSa))
                    Detail(R.drawable.ic_music_note, "Student's Sa", inFull(if (teaching) record.otherSa else record.mySa))
                }
                if (record.note.isNotEmpty()) {
                    Panel {
                        PanelTitle("Class note")
                        Text(record.note)
                    }
                }
                if (teaching) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconTextButton(R.drawable.ic_edit_note, if (record.note.isEmpty()) "Add a note" else "Change note", Modifier.weight(1f)) { writing = true }
                        IconTextButton(R.drawable.ic_share, "Share", Modifier.weight(1f)) {
                            shareText(context, times.message(record), "Share this class")
                        }
                    }
                    TextButton(
                        onClick = { deleting = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete this class") }
                }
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

@Composable
private fun IconTextButton(@DrawableRes icon: Int, text: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        Text(text, Modifier.padding(start = 8.dp))
    }
}

private fun inFull(sa: Shruti): String = "${sa.name} (${sa.kattai} kattai)"

@Composable
private fun Detail(@DrawableRes icon: Int, label: String, value: String) {
    Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Note(label)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
