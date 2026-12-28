package app.shruticall.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shruticall.BuildConfig
import app.shruticall.audio.VoiceTest
import app.shruticall.call.UnknownServerException
import app.shruticall.call.entryPass
import app.shruticall.data.ClassLink
import app.shruticall.data.ClassRecord
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Store
import app.shruticall.data.Student
import app.shruticall.data.lengthText
import app.shruticall.data.signed
import app.shruticall.data.totalText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
fun HomeScreen(
    store: Store,
    profile: Profile,
    lastClass: ClassLink?,
    classes: List<ClassRecord>,
    message: String?,
    onDismissMessage: () -> Unit,
    onEditProfile: () -> Unit,
    onLinkPasted: (ClassLink) -> Unit,
    onJoin: (ClassLink, Role, Student?) -> Unit,
    onHistory: (of: Student?) -> Unit,
    withMicrophone: (action: () -> Unit) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header(profile, onEditProfile)
        if (message != null) {
            Panel {
                Text(message)
                TextButton(onClick = onDismissMessage) { Text("OK") }
            }
        }
        if (profile.role == Role.TEACHER) {
            TeacherHome(store, profile, classes, onJoin, onHistory)
        } else {
            StudentHome(lastClass, classes, onLinkPasted, onJoin, onHistory)
        }
        TryTheShift(withMicrophone)
        Note("Use wired earphones for class. Bluetooth makes singing sound like a phone call.")
    }
}

@Composable
private fun Header(profile: Profile, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                profile.name,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Sa on ${profile.sa.name} (${profile.sa.kattai} kattai)",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = onEdit) { Text("Change") }
    }
}

// ---- teacher ----

@Composable
private fun TeacherHome(
    store: Store,
    profile: Profile,
    classes: List<ClassRecord>,
    onJoin: (ClassLink, Role, Student?) -> Unit,
    onHistory: (of: Student?) -> Unit,
) {
    var server by remember { mutableStateOf(store.server) }
    var editingServer by remember { mutableStateOf(store.server.isEmpty()) }
    var students by remember { mutableStateOf(store.students) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Student?>(null) }
    var renewing by remember { mutableStateOf<Student?>(null) }
    var removing by remember { mutableStateOf<Student?>(null) }
    val times = rememberClassTimes()
    val context = LocalContext.current

    if (editingServer) {
        ServerSetup(server, onDone = {
            store.server = it
            server = it
            editingServer = false
        })
        return
    }

    fun linkFor(student: Student) = ClassLink(student.code, student.key, server, profile.name, profile.sa)

    fun save(list: List<Student>) {
        store.students = list
        students = list
    }

    Panel {
        PanelTitle("Your students")
        if (students.isEmpty()) {
            Note("Add a student to get a class link for them. It works for every class, and anyone who has it can join.")
        }
        students.forEachIndexed { i, student ->
            if (i > 0) HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        student.name,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box {
                        TextButton(onClick = { menuFor = student }) { Text("More") }
                        DropdownMenu(expanded = menuFor == student, onDismissRequest = { menuFor = null }) {
                            DropdownMenuItem(text = { Text("Class history") }, onClick = {
                                menuFor = null
                                onHistory(student)
                            })
                            DropdownMenuItem(text = { Text("Make a new link") }, onClick = {
                                menuFor = null
                                renewing = student
                            })
                            DropdownMenuItem(text = { Text("Remove") }, onClick = {
                                menuFor = null
                                removing = student
                            })
                        }
                    }
                }
                classes.firstOrNull { it.key == student.id }?.let { last ->
                    Note("Last class ${times.day(last)}, ${lengthText(last.length)}")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onJoin(linkFor(student), Role.TEACHER, student) }, modifier = Modifier.weight(1f)) {
                        Text("Start class")
                    }
                    OutlinedButton(onClick = { share(context, linkFor(student)) }, modifier = Modifier.weight(1f)) {
                        Text("Share link")
                    }
                }
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Add a student")
        }
    }
    if (classes.isNotEmpty()) {
        Panel {
            PanelTitle("Class history")
            val (month, latest) = times.byMonth(classes).first()
            Note("${times.name(month)}: ${totalText(latest)}")
            OutlinedButton(onClick = { onHistory(null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("See all classes")
            }
        }
    }
    TextButton(onClick = { editingServer = true }) { Text("Change class server") }

    if (adding) {
        AddStudent(
            onAdd = {
                save(students + Student(it))
                adding = false
            },
            onCancel = { adding = false },
        )
    }
    renewing?.let { student ->
        Confirm(
            title = "Make a new link for ${student.name}?",
            text = "Use this if someone else got the link. The old one stops working, so send ${student.name} the new one.",
            action = "Make new link",
            onConfirm = { save(students.map { if (it == student) it.withNewLink() else it }) },
            onClose = { renewing = null },
        )
    }
    removing?.let { student ->
        Confirm(
            title = "Remove ${student.name}?",
            text = "Their class link stops working. Their past classes stay under See all classes.",
            action = "Remove",
            onConfirm = { save(students - student) },
            onClose = { removing = null },
        )
    }
}

@Composable
private fun ServerSetup(current: String, onDone: (serverId: String) -> Unit) {
    val scope = rememberCoroutineScope()
    var id by rememberSaveable { mutableStateOf(current) }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    Panel {
        PanelTitle("Connect your class server")
        Note("In LiveKit Cloud, open your project's Settings and turn on Development token server. The ID to copy is just below that switch.")
        if (current.isNotEmpty()) Note("If you change it, share your class links again. The old ones will stop working.")
        OutlinedTextField(
            value = id,
            onValueChange = {
                id = it.trim()
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Token server ID") },
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            singleLine = true,
        )
        Button(
            onClick = {
                checking = true
                scope.launch {
                    problem = problemWith(id)
                    checking = false
                    if (problem == null) onDone(id)
                }
            },
            enabled = ClassLink.isServerId(id) && !checking,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (checking) "Checking" else "Save") }
        if (current.isNotEmpty()) TextButton(onClick = { onDone(current) }) { Text("Cancel") }
    }
}

/** Tries the ID out now, because a wrong one would otherwise show up only when a class starts. */
private suspend fun problemWith(serverId: String): String? = try {
    entryPass(serverId, room = "setup-check", identity = "setup-check")
    null
} catch (e: UnknownServerException) {
    "LiveKit doesn't know this ID. Check that the switch is on, and copy the ID just below it, not the project ID or API key."
} catch (e: IOException) {
    "Couldn't reach LiveKit. Check your internet and try again."
}

@Composable
private fun AddStudent(onAdd: (String) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Add a student") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Student's name") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onAdd(name.trim()) }, enabled = name.isNotBlank()) { Text("Add") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

private fun share(context: Context, link: ClassLink) {
    val text = "Join my music class. This link is only for you, so please don't forward it. ${link.toUrl(BuildConfig.LINK_PAGE)}"
    shareText(context, text, "Share class link")
}

// ---- student ----

@Composable
private fun StudentHome(
    lastClass: ClassLink?,
    classes: List<ClassRecord>,
    onLinkPasted: (ClassLink) -> Unit,
    onJoin: (ClassLink, Role, Student?) -> Unit,
    onHistory: (of: Student?) -> Unit,
) {
    var pasted by rememberSaveable { mutableStateOf("") }
    val found = remember(pasted) { ClassLink.parse(pasted) }
    val times = rememberClassTimes()
    if (lastClass != null) {
        Panel {
            PanelTitle("${lastClass.teacher}'s class")
            Note("They sing in ${lastClass.teacherSa.name}. You'll hear them in your own shruti.")
            Button(
                onClick = { onJoin(lastClass, Role.STUDENT, null) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Join class") }
        }
    }
    classes.firstOrNull()?.let { last ->
        Panel {
            PanelTitle("Your last class")
            Note("${times.day(last)} with ${last.name}, ${times.span(last)}")
            if (last.note.isNotEmpty()) Text(last.note)
            OutlinedButton(onClick = { onHistory(null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("See all classes")
            }
        }
    }
    Panel {
        PanelTitle(if (lastClass == null) "Join your class" else "Join a different class")
        Note("Tap the link your teacher sent, or paste it here.")
        OutlinedTextField(
            value = pasted,
            onValueChange = { pasted = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Class link") },
            isError = pasted.isNotBlank() && found == null,
            supportingText = if (pasted.isNotBlank() && found == null) {
                { Text("That doesn't look like a class link. Copy the whole message and try again.") }
            } else {
                null
            },
            maxLines = 3,
        )
        OutlinedButton(
            onClick = {
                if (found != null) {
                    pasted = ""
                    onLinkPasted(found)
                }
            },
            enabled = found != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Use this link") }
    }
}

// ---- trying the shift without a call ----

@Composable
private fun TryTheShift(withMicrophone: (action: () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var semitones by rememberSaveable { mutableIntStateOf(7) }
    var step by remember { mutableStateOf<VoiceTest.Step?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    Panel {
        PanelTitle("Hear your voice shifted")
        Note("Sing for 6 seconds. You'll hear it as you sang it, then shifted.")
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { semitones-- }, enabled = step == null && semitones > -12) { Text("Lower") }
            Text(signed(semitones), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { semitones++ }, enabled = step == null && semitones < 12) { Text("Higher") }
        }
        Button(
            onClick = {
                withMicrophone {
                    problem = null
                    scope.launch {
                        try {
                            VoiceTest.run(semitones) { step = it }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            problem = "Couldn't use the microphone. Close other apps that use it and try again."
                        } finally {
                            step = null
                        }
                    }
                }
            },
            enabled = step == null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                when (step) {
                    null -> "Record"
                    VoiceTest.Step.RECORDING -> "Sing now"
                    VoiceTest.Step.ORIGINAL -> "Playing as you sang it"
                    VoiceTest.Step.SHIFTED -> "Playing shifted"
                },
            )
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
