package app.shruticall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.shruticall.BuildConfig
import app.shruticall.R
import app.shruticall.call.ClassServer
import app.shruticall.call.RefusedException
import app.shruticall.call.UnknownServerException
import app.shruticall.call.cloudPass
import app.shruticall.data.ClassLink
import kotlinx.coroutines.launch
import java.io.IOException

/** Where a teacher says which server runs their classes: one of their own, or LiveKit Cloud. */
@Composable
fun ServerSetup(current: String, onDone: (server: String) -> Unit) {
    val scope = rememberCoroutineScope()
    var cloud by rememberSaveable { mutableStateOf(ClassLink.isCloudId(current)) }
    var address by rememberSaveable { mutableStateOf(if (cloud) BuildConfig.CLASS_SERVER else current) }
    var id by rememberSaveable { mutableStateOf(if (cloud) current else "") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val server = if (cloud) id else ClassLink.toAddress(address)

    Text("Connect your class server", style = MaterialTheme.typography.headlineMedium)
    Text(
        if (current.isEmpty()) {
            "Your classes run through it. You set it up once."
        } else {
            "If you change it, send your class links again. The old ones will stop working."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TwoWay("Your own", "LiveKit Cloud", secondPicked = cloud, onPick = {
        cloud = it
        problem = null
    })
    Panel {
        if (cloud) {
            Note("Ready in two minutes, but free for only about 40 hours of class a month.")
            Step(1, "Make a free LiveKit project, and open its Settings.")
            Page("Open LiveKit", "https://cloud.livekit.io")
            Step(2, "Turn on Development token server.")
            Step(3, "Copy the ID just below that switch, and paste it here.")
            Field("Token server ID", id, problem) {
                id = it.trim()
                problem = null
            }
        } else {
            Note("Free for as many classes as you like. Setting it up takes about half an hour, and is easiest on a computer.")
            Step(1, "Set up your server.")
            Page("Open the guide", BuildConfig.SERVER_GUIDE)
            Step(2, "Type its address here.")
            Field("Server address", address, problem) {
                address = it
                problem = null
            }
        }
    }
    BigButton(
        if (checking) "Checking" else "Connect",
        enabled = !checking && if (cloud) ClassLink.isCloudId(server) else ClassLink.isAddress(server),
        onClick = {
            checking = true
            scope.launch {
                problem = problemWith(server)
                checking = false
                if (problem == null) onDone(server)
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

/** Opens a web page that belongs to the step above. */
@Composable
private fun Page(label: String, address: String) {
    val browser = LocalUriHandler.current
    OutlinedButton(onClick = { browser.openUri(address) }, Modifier.padding(start = 44.dp)) {
        Text(label)
        Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(18.dp))
    }
}

@Composable
private fun Field(label: String, value: String, problem: String?, onChange: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        trailingIcon = {
            IconButton(onClick = { clipboard.getText()?.let { onChange(it.text) } }) {
                Icon(painterResource(R.drawable.ic_paste), contentDescription = "Paste")
            }
        },
        isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
    )
}

/** Tries the server out now, because a wrong one would otherwise show up only when a class starts. */
private suspend fun problemWith(server: String): String? = try {
    if (ClassLink.isAddress(server)) ClassServer(server).googleClientId() else cloudPass(server, room = "setup-check", identity = "setup-check")
    null
} catch (e: UnknownServerException) {
    "LiveKit doesn't know this ID. Check that the switch is on, and copy the ID just below it, not the project ID or API key."
} catch (e: RefusedException) {
    "There is something at this address, but it isn't a class server."
} catch (e: IOException) {
    if (ClassLink.isAddress(server)) {
        "Couldn't reach a class server at this address. Check it, and your internet. A new server needs about five minutes."
    } else {
        "Couldn't reach LiveKit. Check your internet and try again."
    }
}
