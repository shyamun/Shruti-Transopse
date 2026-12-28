package app.shruticall.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.shruticall.BuildConfig
import app.shruticall.R
import app.shruticall.audio.VoiceTest
import app.shruticall.call.UnknownServerException
import app.shruticall.call.entryPass
import app.shruticall.data.ClassLink
import app.shruticall.data.ClassRecord
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Store
import app.shruticall.data.Student
import app.shruticall.data.signed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

/** What is open on top of the home screen. */
private enum class Open { YOU, VOICE_TEST, NEW_STUDENT, LINK }

@Composable
fun HomeScreen(
    store: Store,
    profile: Profile,
    classes: List<ClassRecord>,
    lastClass: ClassLink?,
    message: String?,
    onDismissMessage: () -> Unit,
    onEditProfile: () -> Unit,
    onLinkPasted: (ClassLink) -> Unit,
    onJoin: (ClassLink, Role, Student?) -> Unit,
    onPastClasses: (studentId: String) -> Unit,
    withMicrophone: (action: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<Open?>(null) }
    var server by remember { mutableStateOf(store.server) }
    var changingServer by rememberSaveable { mutableStateOf(false) }
    var students by remember { mutableStateOf(store.students) }
    val teaching = profile.role == Role.TEACHER
    val settingUp = teaching && (server.isEmpty() || changingServer)

    fun linkFor(student: Student) = ClassLink(student.code, student.key, server, profile.name, profile.sa)

    fun save(list: List<Student>) {
        store.students = list
        students = list
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TopBar("Shruti Call") {
                Surface(
                    onClick = { open = Open.YOU },
                    shape = CircleShape,
                    modifier = Modifier.semantics { contentDescription = "Your details" },
                ) { Avatar(profile.name, 40.dp) }
            }
            if (message != null) {
                Panel {
                    Text(message)
                    TextButton(onClick = onDismissMessage) { Text("OK") }
                }
            }
            when {
                settingUp -> ServerSetup(
                    current = server,
                    onDone = {
                        store.server = it
                        server = it
                        changingServer = false
                    },
                )
                teaching -> Students(
                    students = students,
                    classes = classes,
                    linkFor = ::linkFor,
                    onStart = { onJoin(linkFor(it), Role.TEACHER, it) },
                    onPastClasses = onPastClasses,
                    onSave = ::save,
                )
                else -> StudentHome(profile, lastClass, onJoin) { open = Open.LINK }
            }
            if (!settingUp) {
                EarphonesHint()
                TextButton(onClick = { open = Open.VOICE_TEST }, Modifier.align(Alignment.CenterHorizontally)) {
                    Icon(painterResource(R.drawable.ic_graphic_eq), contentDescription = null, modifier = Modifier.size(20.dp))
                    Text("Hear your voice shifted", Modifier.padding(start = 8.dp))
                }
            }
            Box(Modifier.size(if (teaching) 88.dp else 8.dp)) // Room for the button below.
        }
        if (teaching && !settingUp) {
            ExtendedFloatingActionButton(
                text = { Text("New student") },
                // Compose reads out only the icon of this kind of button, not its text.
                icon = { Icon(painterResource(R.drawable.ic_person_add), contentDescription = "New student") },
                onClick = { open = Open.NEW_STUDENT },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }

    when (open) {
        Open.YOU -> You(
            profile = profile,
            onEdit = onEditProfile,
            onServer = if (teaching && server.isNotEmpty()) ({ changingServer = true }) else null,
            onVoiceTest = { open = Open.VOICE_TEST },
            onClose = { if (open == Open.YOU) open = null },
        )
        Open.VOICE_TEST -> TryTheShift(withMicrophone, onClose = { open = null })
        Open.NEW_STUDENT -> NewStudent(
            onAdd = { name ->
                val student = Student(name)
                save(students + student)
                open = null
                shareClass(context, linkFor(student))
            },
            onClose = { open = null },
        )
        Open.LINK -> JoinWithLink(
            onLink = { link ->
                open = null
                onLinkPasted(link)
                onJoin(link, Role.STUDENT, null)
            },
            onClose = { open = null },
        )
        null -> Unit
    }
}

/** Your own details and settings, behind your picture. */
@Composable
private fun You(profile: Profile, onEdit: () -> Unit, onServer: (() -> Unit)?, onVoiceTest: () -> Unit, onClose: () -> Unit) {
    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Avatar(profile.name, 56.dp)
            Column {
                SheetTitle(profile.name)
                Note("${if (profile.role == Role.TEACHER) "Teacher" else "Student"}, Sa on ${profile.sa.name} (${profile.sa.kattai} kattai)")
            }
        }
        Column {
            Action(R.drawable.ic_edit, "Change your details") {
                onClose()
                onEdit()
            }
            Action(R.drawable.ic_graphic_eq, "Hear your voice shifted", onClick = onVoiceTest)
            if (onServer != null) {
                Action(R.drawable.ic_settings, "Class server") {
                    onClose()
                    onServer()
                }
            }
        }
    }
}

// ---- teacher ----

@Composable
private fun Students(
    students: List<Student>,
    classes: List<ClassRecord>,
    linkFor: (Student) -> ClassLink,
    onStart: (Student) -> Unit,
    onPastClasses: (studentId: String) -> Unit,
    onSave: (List<Student>) -> Unit,
) {
    val context = LocalContext.current
    val times = rememberClassTimes()
    var chosen by remember { mutableStateOf<Student?>(null) }
    var renewing by remember { mutableStateOf<Student?>(null) }
    var removing by remember { mutableStateOf<Student?>(null) }

    fun lastOn(student: Student) = classes.firstOrNull { it.key == student.id }?.let { "Last class ${times.day(it)}" } ?: "No classes yet"

    if (students.isEmpty()) {
        Panel {
            PanelTitle("Add your first student")
            Note("You'll get a link to send them. The same link works for every class.")
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(GroupGap)) {
            Text("Your students", Modifier.padding(start = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
            students.forEachIndexed { i, student ->
                Entry(
                    title = student.name,
                    detail = lastOn(student),
                    shape = groupShape(i, students.size),
                    onClick = { chosen = student },
                    start = { Avatar(student.name, 44.dp) },
                    end = {
                        FilledTonalButton(onClick = { onStart(student) }, contentPadding = PaddingValues(horizontal = 16.dp)) {
                            Icon(painterResource(R.drawable.ic_videocam), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Start", Modifier.padding(start = 8.dp))
                        }
                    },
                )
            }
        }
    }

    chosen?.let { student ->
        Sheet(onClose = { chosen = null }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Avatar(student.name, 56.dp)
                Column {
                    SheetTitle(student.name)
                    Note(lastOn(student))
                }
            }
            BigButton("Start class", icon = R.drawable.ic_videocam, onClick = {
                chosen = null
                onStart(student)
            })
            Column {
                Action(R.drawable.ic_share, "Send class link") {
                    chosen = null
                    shareClass(context, linkFor(student))
                }
                Action(R.drawable.ic_event_note, "Past classes") {
                    chosen = null
                    onPastClasses(student.id)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Action(R.drawable.ic_link, "Make a new link") {
                    chosen = null
                    renewing = student
                }
                Action(R.drawable.ic_delete, "Remove student", danger = true) {
                    chosen = null
                    removing = student
                }
            }
        }
    }
    renewing?.let { student ->
        Confirm(
            title = "Make a new link for ${student.name}?",
            text = "Use this if someone else got the link. The old one stops working, so send ${student.name} the new one.",
            action = "Make new link",
            onConfirm = { onSave(students.map { if (it == student) it.withNewLink() else it }) },
            onClose = { renewing = null },
        )
    }
    removing?.let { student ->
        Confirm(
            title = "Remove ${student.name}?",
            text = "Their class link stops working. Their past classes stay in the Classes tab.",
            action = "Remove",
            onConfirm = { onSave(students - student) },
            onClose = { removing = null },
        )
    }
}

@Composable
private fun NewStudent(onAdd: (String) -> Unit, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    Sheet(onClose) {
        SheetTitle("New student")
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Student's name") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        Note("They get their own link, which works for every class. Anyone who has it can join.")
        BigButton("Add and send link", icon = R.drawable.ic_share, enabled = name.isNotBlank(), onClick = { onAdd(name.trim()) })
    }
}

/** Sends a class link through WhatsApp, or whatever the teacher picks. */
fun shareClass(context: Context, link: ClassLink) {
    val text = "Join my music class. This link is only for you, so please don't forward it. ${link.toUrl(BuildConfig.LINK_PAGE)}"
    shareText(context, text, "Send class link")
}

// ---- a teacher's first setup ----

@Composable
private fun ServerSetup(current: String, onDone: (serverId: String) -> Unit) {
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var id by rememberSaveable { mutableStateOf(current) }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    Text("Connect your class server", style = MaterialTheme.typography.headlineMedium)
    Text(
        if (current.isEmpty()) {
            "LiveKit carries your classes. You set it up once, and it's free to start."
        } else {
            "If you change it, send your class links again. The old ones will stop working."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Panel {
        Step(1, "Make a free LiveKit project, and open its Settings.")
        OutlinedButton(onClick = { browser.openUri("https://cloud.livekit.io") }, Modifier.padding(start = 44.dp)) {
            Text("Open LiveKit")
            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(18.dp))
        }
        Step(2, "Turn on Development token server.")
        Step(3, "Copy the ID just below that switch, and paste it here.")
        OutlinedTextField(
            value = id,
            onValueChange = {
                id = it.trim()
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Token server ID") },
            trailingIcon = {
                IconButton(onClick = { clipboard.getText()?.let { id = it.text.trim() } }) {
                    Icon(painterResource(R.drawable.ic_paste), contentDescription = "Paste")
                }
            },
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
    }
    BigButton(
        if (checking) "Checking" else "Connect",
        enabled = ClassLink.isServerId(id) && !checking,
        onClick = {
            checking = true
            scope.launch {
                problem = problemWith(id)
                checking = false
                if (problem == null) onDone(id)
            }
        },
    )
    if (current.isNotEmpty()) TextButton(onClick = { onDone(current) }) { Text("Cancel") }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.labelLarge) }
        }
        Text(text, Modifier.weight(1f))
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

// ---- student ----

@Composable
private fun StudentHome(profile: Profile, lastClass: ClassLink?, onJoin: (ClassLink, Role, Student?) -> Unit, onHaveLink: () -> Unit) {
    if (lastClass == null) {
        Panel {
            Text("Join your class", style = MaterialTheme.typography.headlineSmall)
            Text("Tap the link your teacher sent you. If that doesn't open the app, copy the link and paste it here.")
            BigButton("Join with a link", icon = R.drawable.ic_link, onClick = onHaveLink)
        }
        return
    }
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Avatar(lastClass.teacher, 88.dp)
            Text(
                "${lastClass.teacher}'s class",
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Note("They sing in ${lastClass.teacherSa.name}. You'll hear them in your ${profile.sa.name}.")
        }
        BigButton("Join class", icon = R.drawable.ic_videocam, onClick = { onJoin(lastClass, Role.STUDENT, null) })
        OutlinedButton(onClick = onHaveLink, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Join with another link") }
    }
}

@Composable
private fun JoinWithLink(onLink: (ClassLink) -> Unit, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var pasted by rememberSaveable { mutableStateOf("") }
    val found = remember(pasted) { ClassLink.parse(pasted) }
    val wrong = pasted.isNotBlank() && found == null
    Sheet(onClose) {
        SheetTitle("Join with a link")
        OutlinedTextField(
            value = pasted,
            onValueChange = { pasted = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Class link") },
            trailingIcon = {
                IconButton(onClick = { clipboard.getText()?.let { pasted = it.text } }) {
                    Icon(painterResource(R.drawable.ic_paste), contentDescription = "Paste")
                }
            },
            isError = wrong,
            supportingText = {
                Text(
                    when {
                        wrong -> "That isn't a class link. Copy your teacher's whole message and try again."
                        found != null -> "${found.teacher}'s class"
                        else -> "Copy the message from your teacher, then paste it here."
                    },
                )
            },
            maxLines = 3,
            shape = RoundedCornerShape(16.dp),
        )
        BigButton("Join class", icon = R.drawable.ic_videocam, enabled = found != null, onClick = { found?.let(onLink) })
    }
}

// ---- trying the shift without a call ----

@Composable
private fun TryTheShift(withMicrophone: (action: () -> Unit) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var semitones by rememberSaveable { mutableIntStateOf(7) }
    var step by remember { mutableStateOf<VoiceTest.Step?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    Sheet(onClose) {
        SheetTitle("Hear your voice shifted")
        Note("Sing for 6 seconds. You'll hear it as you sang it, then shifted.")
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(onClick = { semitones-- }, Modifier.size(56.dp), enabled = step == null && semitones > -12) {
                Icon(painterResource(R.drawable.ic_remove), contentDescription = "Lower")
            }
            Text(
                signed(semitones),
                Modifier.size(width = 88.dp, height = 48.dp),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            FilledTonalIconButton(onClick = { semitones++ }, Modifier.size(56.dp), enabled = step == null && semitones < 12) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "Higher")
            }
        }
        BigButton(
            when (step) {
                null -> "Record"
                VoiceTest.Step.RECORDING -> "Sing now"
                VoiceTest.Step.ORIGINAL -> "Playing as you sang it"
                VoiceTest.Step.SHIFTED -> "Playing shifted"
            },
            icon = R.drawable.ic_mic,
            enabled = step == null,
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
        )
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
