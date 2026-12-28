package app.shruticall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.shruticall.data.Profile
import app.shruticall.data.Role
import app.shruticall.data.Shruti

/** Asked once, then reachable from the home screen. */
@Composable
fun ProfileScreen(current: Profile?, onDone: (name: String, role: Role, sa: Shruti) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current?.name.orEmpty()) }
    var teacher by rememberSaveable { mutableStateOf(current?.role == Role.TEACHER) }
    var note by rememberSaveable { mutableIntStateOf(current?.sa?.note ?: 0) }
    var high by rememberSaveable { mutableStateOf(current?.sa?.high ?: false) }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            if (current == null) "Set your shruti" else "Your details",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Panel {
            TwoWay("I'm learning", "I teach", secondPicked = teacher, onPick = { teacher = it })
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Your name") },
                singleLine = true,
            )
        }
        Panel {
            PanelTitle("Where is your Sa?")
            ShrutiKeyboard(selected = note, onSelect = { note = it })
            TwoWay("Lower voice", "Higher voice", secondPicked = high, onPick = { high = it })
            Note("Most men have a lower voice. Most women and children have a higher one.")
        }
        Button(
            onClick = { onDone(name.trim(), if (teacher) Role.TEACHER else Role.STUDENT, Shruti(note, high)) },
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text("Save") }
    }
}
