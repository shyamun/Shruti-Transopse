package app.shruticall.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.shruticall.R
import app.shruticall.data.Account
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Shruti

/** Asked once, then reachable from your picture on the home screen. [account] is there if they have just signed in. */
@Composable
fun ProfileScreen(current: Profile?, account: Account?, onCancel: () -> Unit, onDone: (name: String, role: Role, sa: Shruti) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current?.name ?: account?.name.orEmpty().take(40)) }
    var teacher by rememberSaveable { mutableStateOf(current?.role == Role.TEACHER) }
    var note by rememberSaveable { mutableIntStateOf(current?.sa?.note ?: 0) }
    var high by rememberSaveable { mutableStateOf(current?.sa?.high ?: false) }

    if (current != null) BackHandler(onBack = onCancel)
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (current == null) {
            Column(Modifier.padding(top = 32.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (account == null) "Welcome to Shruti Call" else "About you", style = MaterialTheme.typography.headlineMedium)
                Text(
                    if (account == null) {
                        "Music class online, where you and your teacher each sing in your own shruti."
                    } else {
                        "So that you and your teacher can each sing in your own shruti."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TopBar("Your details", onBack = onCancel)
        }
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Choice(R.drawable.ic_music_note, "I'm learning", picked = !teacher, Modifier.weight(1f)) { teacher = false }
            Choice(R.drawable.ic_school, "I teach", picked = teacher, Modifier.weight(1f)) { teacher = true }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Your name") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        Panel {
            PanelTitle("Where is your Sa?")
            ShrutiKeyboard(selected = note, onSelect = { note = it })
            TwoWay("Lower voice", "Higher voice", secondPicked = high, onPick = { high = it })
            Note("Most men have a lower voice. Most women and children have a higher one.")
        }
        BigButton(
            "Save",
            onClick = { onDone(name.trim(), if (teacher) Role.TEACHER else Role.STUDENT, Shruti(note, high)) },
            modifier = Modifier.padding(bottom = 24.dp),
            enabled = name.isNotBlank(),
        )
    }
}

@Composable
private fun Choice(@DrawableRes icon: Int, label: String, picked: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = picked,
        onClick = onPick,
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = if (picked) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariant,
        border = BorderStroke(2.dp, if (picked) colors.primary else Color.Transparent),
    ) {
        Column(
            Modifier.padding(vertical = 20.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
