package app.shruticall

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shruticall.call.CallManager
import app.shruticall.data.ClassLink
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Store
import app.shruticall.ui.CallScreen
import app.shruticall.ui.HomeScreen
import app.shruticall.ui.ProfileScreen
import app.shruticall.ui.ShrutiTheme

class MainActivity : ComponentActivity() {

    private lateinit var store: Store
    private var lastClass by mutableStateOf<ClassLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        lastClass = store.lastClass
        if (savedInstanceState == null) openLink(intent)
        enableEdgeToEdge()
        setContent {
            ShrutiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App(store, lastClass, ::keepLink)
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
        CallManager.resumeCamera()
    }

    override fun onStop() {
        if (!isChangingConfigurations) CallManager.pauseCamera()
        super.onStop()
    }

    /** A class link was tapped in WhatsApp or a browser. */
    private fun openLink(intent: Intent?) {
        val link = intent?.dataString?.let(ClassLink::parse) ?: return
        // A teacher checking their own link should not turn into their own student.
        if (store.students.none { it.code == link.code }) keepLink(link)
    }

    private fun keepLink(link: ClassLink) {
        store.lastClass = link
        lastClass = link
    }
}

@Composable
private fun App(store: Store, lastClass: ClassLink?, onLink: (ClassLink) -> Unit) {
    val call by CallManager.state.collectAsStateWithLifecycle()
    var profile by remember { mutableStateOf(store.profile) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val withPermissions = rememberPermissionAsker()
    val context = LocalContext.current
    val known = profile

    when {
        call.phase != CallManager.Phase.IDLE -> CallScreen(
            state = call,
            onToggleCamera = {
                withPermissions(listOf(Manifest.permission.CAMERA), Manifest.permission.CAMERA) { CallManager.toggleCamera() }
            },
        )
        known == null || editing -> ProfileScreen(known) { name, role, sa ->
            store.profile = Profile(known?.id.orEmpty(), name, role, sa)
            profile = store.profile
            editing = false
        }
        else -> HomeScreen(
            store = store,
            profile = known,
            lastClass = lastClass,
            message = call.message,
            onDismissMessage = CallManager::clearMessage,
            onEditProfile = { editing = true },
            onLinkPasted = onLink,
            onJoin = { link, role, studentName ->
                withPermissions(callPermissions(), Manifest.permission.RECORD_AUDIO) {
                    CallManager.join(context, link, role, studentName)
                }
            },
            withMicrophone = { action ->
                withPermissions(listOf(Manifest.permission.RECORD_AUDIO), Manifest.permission.RECORD_AUDIO, action)
            },
        )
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
