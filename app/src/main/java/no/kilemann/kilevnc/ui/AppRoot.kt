package no.kilemann.kilevnc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import no.kilemann.kilevnc.data.AppViewModel
import no.kilemann.kilevnc.data.Screen

private val Scheme = darkColorScheme(
    primary = Color(0xFF4FD1B5), onPrimary = Color(0xFF00201A),
    secondary = Color(0xFF9CCBC0),
    background = Color(0xFF101418), onBackground = Color(0xFFE3E8EA),
    surface = Color(0xFF101418), onSurface = Color(0xFFE3E8EA),
    surfaceVariant = Color(0xFF1F2A2E), onSurfaceVariant = Color(0xFFB4C2C4),
    surfaceContainer = Color(0xFF172024), surfaceContainerHigh = Color(0xFF1F2A2E),
    error = Color(0xFFFFB4A8),
)

@Composable
fun AppRoot(vm: AppViewModel) {
    MaterialTheme(colorScheme = Scheme) {
        Surface(Modifier.fillMaxSize()) {
            BackHandler(enabled = vm.screen != Screen.Devices) { vm.requestBack() }
            when (val s = vm.screen) {
                is Screen.Devices -> DevicesScreen(vm)
                is Screen.Info -> InfoScreen(vm)
                is Screen.Edit -> key(s.device.id) { EditScreen(vm, s.device, s.isNew) }
                is Screen.Grid -> GridScreen(vm)
                is Screen.Remote -> vm.session(s.id)?.let { session -> key(s.id) { RemoteScreen(vm, session) } }
            }
            vm.confirmDisconnect?.let { name ->
                AlertDialog(
                    onDismissRequest = { vm.answerDisconnect(false) },
                    title = { Text("Koble fra $name?") },
                    text = { Text("Maskinen og programmene på den fortsetter å kjøre.") },
                    confirmButton = { TextButton({ vm.answerDisconnect(true) }) { Text("Koble fra") } },
                    dismissButton = { TextButton({ vm.answerDisconnect(false) }) { Text("Avbryt") } },
                )
            }
        }
    }
}
