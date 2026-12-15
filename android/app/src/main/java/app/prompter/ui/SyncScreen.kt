package app.prompter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.prompter.R
import app.prompter.sync.SyncServer
import kotlinx.coroutines.delay

@Composable
fun SyncScreen(sync: SyncServer, stay: Boolean, onStay: (Boolean) -> Unit, onBack: () -> Unit) {
    var address by remember { mutableStateOf(sync.address()) }
    LaunchedEffect(Unit) { while (true) { address = sync.address(); delay(2000) } }
    val event by sync.event.collectAsStateWithLifecycle()
    val pin by sync.pin.collectAsStateWithLifecycle()
    val port by sync.port.collectAsStateWithLifecycle()
    val paired by sync.paired.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.pc_title), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (address == null) {
                Text(stringResource(R.string.pc_no_wifi), color = Amber)
            } else {
                Text(stringResource(R.string.pc_open), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(port?.let { "$address:$it" } ?: "…", fontSize = 32.sp, fontFamily = Noto, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.pc_pin, pin), fontSize = 32.sp, fontFamily = Noto, fontWeight = FontWeight.SemiBold, color = Amber)
                Text(event?.let { stringResource(it.id, it.detail) } ?: stringResource(R.string.pc_waiting), style = MaterialTheme.typography.titleMedium)
                if (paired > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_remembered, paired), Modifier.weight(1f))
                    TextButton(sync::forgetPaired) { Text(stringResource(R.string.pc_forget)) }
                }
                Toggle(stringResource(R.string.pc_stay), stay, stringResource(R.string.pc_stay_detail), onStay)
                Text(stringResource(R.string.pc_note), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
