package app.shruticall

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shruticall.call.CallManager
import app.shruticall.data.Accounts
import app.shruticall.data.ClassLink
import app.shruticall.data.ClassRecord
import app.shruticall.data.History
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Store
import app.shruticall.data.Student
import app.shruticall.ui.CallScreen
import app.shruticall.ui.ClassesScreen
import app.shruticall.ui.HomeScreen
import app.shruticall.ui.ProfileScreen
import app.shruticall.ui.ShrutiTheme
import app.shruticall.ui.SignInScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var store: Store
    private var lastClass by mutableStateOf<ClassLink?>(null)

    /** A class link that was tapped, until the app gets to joining it. */
    private var tapped by mutableStateOf<ClassLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        lastClass = store.lastClass
        // Opening the app from the list of recent apps brings the last link along again, and must not join its class.
        val again = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!again) openLink(intent)
        enableEdgeToEdge()
        setContent {
            ShrutiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App(store, lastClass, ::keepLink, tapped, onTappedDone = { tapped = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    override fun onStart() {
        super.onStart()
        CallManager.screenShown()
    }

    override fun onStop() {
        if (!isChangingConfigurations) CallManager.screenHidden()
        super.onStop()
    }

    /** A class link was tapped in WhatsApp or a browser. */
    private fun openLink(intent: Intent?) {
        val link = intent?.dataString?.let(ClassLink::parse) ?: return
        if (store.students.none { it.code == link.code }) keepLink(link)
        tapped = link
    }

    private fun keepLink(link: ClassLink) {
        store.lastClass = link
        lastClass = link
    }
}

private enum class Tab(val label: String, @DrawableRes val icon: Int, @DrawableRes val picked: Int) {
    HOME("Home", R.drawable.ic_home, R.drawable.ic_home_fill),
    CLASSES("Classes", R.drawable.ic_event_note, R.drawable.ic_event_note_fill),
}

@Composable
private fun App(store: Store, lastClass: ClassLink?, onLink: (ClassLink) -> Unit, tapped: ClassLink?, onTappedDone: () -> Unit) {
    val call by CallManager.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val accounts = remember { Accounts.of(context) }
    val signedIn by accounts.all.collectAsStateWithLifecycle()
    var profile by remember { mutableStateOf(store.profile) }
    var server by remember { mutableStateOf(store.server) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var student by rememberSaveable { mutableStateOf<String?>(null) }
    val withPermissions = rememberPermissionAsker()
    val known = profile

    /** They have said that they'd rather sign in later. */
    var later by rememberSaveable { mutableStateOf(false) }
    /** Something they tapped that a class server only does for people it knows. */
    var waiting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    /** The class server this phone uses: the teacher's own, or the one in the student's class link. */
    val mine = if (known?.role == Role.TEACHER) server else lastClass?.server ?: server
    val account = signedIn.find { it.server == mine }

    /** Whether someone has to sign in before they can use this server. True to the moment, unlike [signedIn]. */
    fun isStrangerTo(server: String) = ClassLink.isAddress(server) && accounts.at(server) == null

    fun join(link: ClassLink, role: Role, who: Student?) {
        if (isStrangerTo(link.server)) {
            waiting = link.server to { join(link, role, who) }
            return
        }
        withPermissions(callPermissions(), Manifest.permission.RECORD_AUDIO) { CallManager.join(context, link, role, who) }
    }

    val signInAt = (waiting?.first ?: mine.takeUnless { later })?.takeIf(::isStrangerTo)

    // Tapping a class link joins the class. The first time, that waits until they have said who they are.
    LaunchedEffect(tapped, known == null) {
        if (tapped == null || known == null) return@LaunchedEffect
        onTappedDone()
        tab = Tab.HOME
        if (call.phase != CallManager.Phase.IDLE) {
            val other = !CallManager.isIn(tapped)
            if (other) Toast.makeText(context, "You're still in another class. Leave it, then tap the link again.", Toast.LENGTH_LONG).show()
            return@LaunchedEffect
        }
        // The same link works for the teacher who sent it.
        val student = store.students.find { it.code == tapped.code }
        join(tapped, if (student == null) Role.STUDENT else Role.TEACHER, student)
    }

    when {
        call.phase != CallManager.Phase.IDLE -> CallScreen(
            state = call,
            onToggleCamera = {
                withPermissions(listOf(Manifest.permission.CAMERA), Manifest.permission.CAMERA) { CallManager.toggleCamera() }
            },
        )
        signInAt != null -> SignInScreen(
            server = signInAt,
            first = known == null,
            onNotNow = {
                waiting = null
                later = true
            },
            onSignedIn = {
                val next = waiting?.second
                accounts.add(it)
                waiting = null
                later = false
                next?.invoke()
            },
        )
        known == null || editing -> ProfileScreen(known, account, onCancel = { editing = false }) { name, role, sa ->
            store.profile = Profile(known?.id.orEmpty(), name, role, sa)
            profile = store.profile
            editing = false
        }
        else -> Column {
            val history = History.of(context)
            val changes by history.changes.collectAsStateWithLifecycle()
            val classes by produceState<List<ClassRecord>?>(null, changes, known.role) {
                value = withContext(Dispatchers.IO) { history.all() }.filter { it.role == known.role }
            }
            Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                when (tab) {
                    Tab.HOME -> HomeScreen(
                        store = store,
                        profile = known,
                        classes = classes.orEmpty(),
                        lastClass = lastClass,
                        server = server,
                        account = account,
                        message = call.message,
                        onDismissMessage = CallManager::clearMessage,
                        onEditProfile = { editing = true },
                        onServer = {
                            store.server = it
                            server = it
                            later = false
                        },
                        onSignIn = if (isStrangerTo(mine)) ({ later = false }) else null,
                        onLinkPasted = onLink,
                        onJoin = ::join,
                        onPastClasses = {
                            student = it
                            tab = Tab.CLASSES
                        },
                        withMicrophone = { action ->
                            withPermissions(listOf(Manifest.permission.RECORD_AUDIO), Manifest.permission.RECORD_AUDIO, action)
                        },
                    )
                    Tab.CLASSES -> {
                        val scope = rememberCoroutineScope()
                        BackHandler { tab = Tab.HOME }
                        classes?.let {
                            ClassesScreen(
                                role = known.role,
                                students = remember { store.students },
                                classes = it,
                                openStudent = student,
                                onOpenStudent = { id -> student = id },
                                onNote = { record, note -> scope.launch(Dispatchers.IO) { history.setNote(record.id, note) } },
                                onDelete = { record -> scope.launch(Dispatchers.IO) { history.delete(record.id) } },
                            )
                        }
                    }
                }
            }
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it,
                        onClick = {
                            tab = it
                            student = null
                        },
                        icon = { Icon(painterResource(if (tab == it) it.picked else it.icon), contentDescription = null) },
                        label = { Text(it.label) },
                    )
                }
            }
        }
    }
}

/** The microphone is essential. The others make the notification and Bluetooth earphones work. */
private fun callPermissions(): List<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}

/**
 * Returns a function that asks for any missing permissions, then runs the action as long as the one
 * it cannot do without was granted.
 */
@Composable
private fun rememberPermissionAsker(): (wanted: List<String>, needed: String, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val asker = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val (needed, action) = waiting ?: return@rememberLauncherForActivityResult
        waiting = null
        if (context.has(needed)) {
            action()
        } else {
            val what = if (needed == Manifest.permission.CAMERA) "camera" else "microphone"
            Toast.makeText(context, "Allow the $what in your phone's app settings first.", Toast.LENGTH_LONG).show()
        }
    }
    return { wanted, needed, action ->
        if (context.has(needed)) {
            action()
        } else {
            waiting = needed to action
            asker.launch(wanted.toTypedArray())
        }
    }
}

private fun Context.has(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
