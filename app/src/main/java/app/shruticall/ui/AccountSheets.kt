package app.shruticall.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.shruticall.R
import app.shruticall.call.ClassServer
import app.shruticall.call.RefusedException
import app.shruticall.call.ask
import app.shruticall.call.tell
import app.shruticall.data.Account
import app.shruticall.data.Accounts
import kotlinx.coroutines.launch
import java.io.IOException

/** Your Google account at the class server. */
@Composable
fun AccountSheet(account: Account, teaching: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val accounts = remember { Accounts.of(context) }
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Avatar(account.name, 56.dp)
            Column {
                SheetTitle(account.name)
                Note(account.email)
            }
        }
        Note("Signed in to your class server, ${account.server}")
        Column {
            Action(R.drawable.ic_logout, "Sign out") {
                accounts.tell(account) {
                    forgetGoogleChoice(context)
                    signOut()
                }
                accounts.remove(account)
                onClose()
            }
            Action(R.drawable.ic_delete, if (deleting) "Deleting your account" else "Delete account", danger = true) { asking = !deleting }
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (asking) {
        Confirm(
            title = "Delete your account?",
            text = if (teaching) {
                "The class server forgets you, and your class links stop working. Your students and past classes stay on this phone."
            } else {
                "The class server forgets you. Your past classes stay on this phone."
            },
            action = "Delete",
            onConfirm = {
                deleting = true
                problem = null
                scope.launch {
                    problem = problemAsking { accounts.ask(account) { deleteAccount() } }
                    deleting = false
                    if (problem == null) {
                        Toast.makeText(context, "Your account is deleted.", Toast.LENGTH_LONG).show()
                        accounts.remove(account)
                        onClose()
                    }
                }
            },
            onClose = { asking = false },
        )
    }
}

/** The owner of a class server decides who can teach there. */
@Composable
fun TeachersSheet(owner: Account, onClose: () -> Unit) {
    val context = LocalContext.current
    val accounts = remember { Accounts.of(context) }
    val scope = rememberCoroutineScope()
    var teachers by remember { mutableStateOf(emptyList<String>()) }
    var email by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun change(question: suspend ClassServer.() -> List<String>) {
        busy = true
        scope.launch {
            problem = problemAsking { teachers = accounts.ask(owner, question) }
            busy = false
        }
    }
    LaunchedEffect(Unit) { change { teachers() } }

    Sheet(onClose) {
        SheetTitle("Teachers")
        Note("You can always teach on your server. Add the Google address of anyone else who should. Students don't need adding.")
        teachers.forEach { teacher ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(teacher, Modifier.weight(1f))
                IconButton(onClick = { removing = teacher }, enabled = !busy) {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = "Remove $teacher")
                }
            }
        }
        OutlinedTextField(
            value = email,
            onValueChange = {
                email = it.trim()
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Google address") },
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        BigButton("Add teacher", icon = R.drawable.ic_person_add, enabled = '@' in email && !busy, onClick = {
            change { addTeacher(email).also { email = "" } }
        })
    }
    removing?.let { teacher ->
        Confirm(
            title = "Remove $teacher?",
            text = "They can't teach on your server any more, and their class links stop working.",
            action = "Remove",
            onConfirm = { change { removeTeacher(teacher) } },
            onClose = { removing = null },
        )
    }
}

/** Asks the class server something, and gives back what to tell the person if that didn't work. */
private suspend fun problemAsking(question: suspend () -> Unit): String? = try {
    question()
    null
} catch (e: RefusedException) {
    if (e.why == "not_an_address") "That isn't a Google address." else "Your class server said no. Try again. (${e.why})"
} catch (e: IOException) {
    "Couldn't reach your class server. Check your internet and try again."
}
