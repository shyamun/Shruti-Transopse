package app.shruticall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shruticall.data.Shruti
import androidx.compose.ui.semantics.Role as SemanticsRole

private val WHITE_KEYS = listOf(0, 2, 4, 5, 7, 9, 11)

/** Black key note, and how many white keys lie to its left. */
private val BLACK_KEYS = listOf(1 to 1, 3 to 2, 6 to 4, 8 to 5, 10 to 6)

/** One octave of a harmonium. Tap the key your Sa sits on; the numbers are kattai. */
@Composable
fun ShrutiKeyboard(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth().height(156.dp).selectableGroup()) {
        val key = maxWidth / 7
        Row(Modifier.fillMaxSize()) {
            WHITE_KEYS.forEach { note ->
                Key(
                    note = note,
                    black = false,
                    selected = note == selected,
                    onSelect = onSelect,
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 1.5.dp),
                )
            }
        }
        BLACK_KEYS.forEach { (note, before) ->
            Key(
                note = note,
                black = true,
                selected = note == selected,
                onSelect = onSelect,
                modifier = Modifier.offset(x = key * before - key * 0.34f).width(key * 0.68f).fillMaxHeight(0.58f),
            )
        }
    }
}

@Composable
private fun Key(note: Int, black: Boolean, selected: Boolean, onSelect: (Int) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val fill = when {
        selected -> colors.primary
        black -> Color(0xFF2B222E)
        else -> Color(0xFFFFFDFA)
    }
    val ink = when {
        selected -> colors.onPrimary
        black -> Color(0xFFF1E9F4)
        else -> Color(0xFF2B222E)
    }
    val shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp, topStart = 2.dp, topEnd = 2.dp)
    val spoken = "${Shruti.NAMES[note]}, ${Shruti.KATTAI[note]} kattai"
    Box(
        modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, if (black) Color.Transparent else colors.outline, shape)
            .selectable(selected = selected, role = SemanticsRole.RadioButton, onClick = { onSelect(note) })
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(Shruti.NAMES[note], color = ink, fontSize = if (black) 12.sp else 17.sp, fontWeight = FontWeight.Bold)
            Text(Shruti.KATTAI[note], color = ink.copy(alpha = 0.75f), fontSize = 12.sp)
        }
    }
}
