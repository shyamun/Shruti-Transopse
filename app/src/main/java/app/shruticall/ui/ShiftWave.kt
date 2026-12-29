package app.shruticall.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shruticall.data.Role
import app.shruticall.data.Shruti
import app.shruticall.data.signed
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * What the shift does, as a picture: a voice leaves the singer's Sa on the left and arrives in the
 * listener's Sa on the right.
 */
@Composable
fun ShiftPicture(singer: String, singerSa: Shruti?, listenerSa: Shruti, singerRole: Role, semitones: Int, on: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Sa(singer, singerSa, if (singerRole == Role.TEACHER) Meaning.Teacher else Meaning.Student)
        Box(Modifier.weight(1f).height(SA_SIZE), contentAlignment = Alignment.Center) {
            ShiftWave(if (on) semitones else 0, if (on) Meaning.Shift else colors.outline, Modifier.fillMaxWidth().height(28.dp))
            Text(
                if (on) signed(semitones) else "Original",
                Modifier
                    .background(colors.surfaceContainer, CircleShape) // A gap between the wave and the number.
                    .padding(5.dp)
                    .background(if (on) Meaning.Shift else colors.surfaceContainerHighest, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                color = if (on) Meaning.OnShift else colors.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Sa("You", listenerSa, if (singerRole == Role.TEACHER) Meaning.Student else Meaning.Teacher)
    }
}

@Composable
private fun Sa(label: String, sa: Shruti?, color: Color) {
    Column(Modifier.widthIn(max = 84.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(SA_SIZE).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Text(sa?.name ?: "–", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A sound wave whose cycles close up on the way when the voice goes up, and spread out when it goes down, by the real ratio. */
@Composable
private fun ShiftWave(semitones: Int, color: Color, modifier: Modifier) {
    val shown by animateFloatAsState(semitones.toFloat(), label = "shift")
    Canvas(modifier) {
        val ratio = 2f.pow(shown / 12f)
        val before = 2 * CYCLES / (1 + ratio) // so that the whole wave always has the same number of cycles
        val middle = size.height / 2
        val height = middle - 4.dp.toPx()
        val path = Path().apply { moveTo(0f, middle) }
        var turn = 0f
        var x = 0f
        while (x < size.width) {
            val along = ((x / size.width - 0.3f) / 0.4f).coerceIn(0f, 1f)
            turn += 2 * PI.toFloat() * before * (1 + (ratio - 1) * along) * STEP / size.width
            x += STEP
            path.lineTo(x, middle - height * sin(turn))
        }
        drawPath(path, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private val SA_SIZE = 48.dp
private const val CYCLES = 9f
private const val STEP = 2f
