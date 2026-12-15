package app.prompter.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.prompter.R

val Amber = Color(0xFFFFC107)
val NoteBlue = Color(0xFF8AB4F8)
val Noto = FontFamily(Font(R.font.noto_sans_regular, FontWeight.Normal), Font(R.font.noto_sans_semibold, FontWeight.SemiBold))

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Amber, onPrimary = Color(0xFF1A1400), background = Color.Black, surface = Color.Black,
            surfaceContainer = Color(0xFF191919), surfaceContainerHigh = Color(0xFF222222), onSurface = Color(0xFFEEEEEE),
            onBackground = Color(0xFFEEEEEE), onSurfaceVariant = Color(0xFFA6A6A6),
            secondaryContainer = Color(0xFF333333), onSecondaryContainer = Color(0xFFEEEEEE),
        ),
        typography = t.copy(
            titleLarge = t.titleLarge.copy(fontFamily = Noto, fontWeight = FontWeight.SemiBold),
            titleMedium = t.titleMedium.copy(fontFamily = Noto, fontWeight = FontWeight.SemiBold),
            bodyLarge = t.bodyLarge.copy(fontFamily = Noto), bodyMedium = t.bodyMedium.copy(fontFamily = Noto),
            labelLarge = t.labelLarge.copy(fontFamily = Noto),
        ),
    ) { Surface(content = content) }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            val back = stringResource(R.string.back)
            TextButton(onBack, Modifier.semantics { contentDescription = back }) { Text("‹", fontSize = 28.sp) }
        }
        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

fun clock(seconds: Int) = "%d:%02d".format(seconds / 60, seconds % 60)
