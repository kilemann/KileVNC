package no.kilemann.kilevnc.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import no.kilemann.kilevnc.BuildConfig
import no.kilemann.kilevnc.data.AppViewModel
import no.kilemann.kilevnc.data.Device
import no.kilemann.kilevnc.data.Screen
import no.kilemann.kilevnc.data.UpdateState
import no.kilemann.kilevnc.rfb.ProbeResult

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(vm: AppViewModel) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("KileVNC")
                        Text(
                            "v${BuildConfig.VERSION_NAME}", Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton({ vm.go(Screen.Info) }) { Icon(Icons.Outlined.Info, "Om appen") }
                    }
                },
                actions = {
                    if (vm.devices.isNotEmpty()) IconButton({ vm.checkAll(manual = true) }, enabled = !vm.checking) { Icon(Icons.Filled.Refresh, "Sjekk status nå") }
                    IconButton({ vm.go(Screen.Edit(Device(), isNew = true)) }) { Icon(Icons.Filled.Add, "Legg til enhet") }
                },
            )
        },
        bottomBar = {
            if (vm.selected.isNotEmpty()) {
                Button(vm::openSelected, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                    Text(if (vm.selected.size == 1) "Vis 1 skjerm" else "Vis ${vm.selected.size} skjermer samtidig")
                }
            }
        },
    ) { pad ->
        if (vm.devices.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Ingen enheter ennå", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Legg til en PC eller Linux-maskin som kjører en VNC-server.",
                    Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button({ vm.go(Screen.Edit(Device(), isNew = true)) }) { Text("Legg til enhet") }
                TextButton({ vm.go(Screen.Info) }) { Text("Hent fra sikkerhetskopi") }
            }
        } else LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            (vm.update as? UpdateState.Available)?.let { u ->
                item {
                    TextButton({ vm.go(Screen.Info) }, Modifier.fillMaxWidth()) { Text("Versjon ${u.release.version} er klar. Trykk for å oppdatere") }
                }
            }
            items(vm.devices, key = { it.id }) { d ->
                Card(
                    Modifier.fillMaxWidth().clickable { vm.openOne(d.id) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(d.id in vm.selected, { vm.toggleSelected(d.id) })
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(d.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (d.port == 5900) d.host else "${d.host}:${d.port}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            StatusLine(vm.status[d.id])
                        }
                        IconButton({ vm.go(Screen.Edit(d, isNew = false)) }) { Icon(Icons.Filled.Edit, "Rediger ${d.name}") }
                    }
                }
            }
            item {
                Text(
                    "Trykk på en enhet for å styre den. Kryss av flere for å se dem samtidig.\n«Klar» betyr at innloggingen virker. Appen logger inn og ut igjen hvert 30. sekund mens listen vises.",
                    Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val Green = Color(0xFF4FD1B5)
private val Amber = Color(0xFFF2C14E)
private val Red = Color(0xFFFF8A7A)

@Composable
private fun StatusLine(r: ProbeResult?) {
    val (color, text) = when (r) {
        null -> Color.Gray to "Sjekker …"
        is ProbeResult.Ready -> Green to "Klar · ${r.ms} ms"
        ProbeResult.WrongPassword -> Red to "Svarer, men passordet stemmer ikke"
        ProbeResult.KeyChanged -> Amber to "Krypteringsnøkkelen er endret. Koble til for å godta"
        is ProbeResult.Problem -> Amber to r.message
        ProbeResult.Refused -> Amber to "Maskinen er på, men VNC-serveren kjører ikke"
        ProbeResult.NotVnc -> Amber to "Svarer, men ikke som VNC-server. Sjekk porten"
        ProbeResult.NoAnswer -> Red to "Svarer ikke: av, i dvale eller utenfor nettet"
        ProbeResult.UnknownHost -> Red to "Finner ikke navnet på nettet"
    }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(text, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(vm: AppViewModel, device: Device, isNew: Boolean) {
    var name by rememberSaveable { mutableStateOf(device.name) }
    var host by rememberSaveable { mutableStateOf(device.host) }
    var port by rememberSaveable { mutableStateOf(device.port.toString()) }
    var user by rememberSaveable { mutableStateOf(device.username) }
    var hideCursor by rememberSaveable { mutableStateOf(device.hideCursor) }
    var password by remember { mutableStateOf(device.password) }
    var show by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (isNew) "Ny enhet" else "Rediger enhet") },
            navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Tilbake") } },
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val field = Modifier.fillMaxWidth().widthIn(max = 560.dp)
            val plain = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
            OutlinedTextField(name, { name = it }, field, label = { Text("Navn") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            OutlinedTextField(host, { host = it }, field, label = { Text("IP-adresse eller maskinnavn") }, singleLine = true, keyboardOptions = plain)
            OutlinedTextField(port, { port = it }, field, label = { Text("Port") }, singleLine = true, isError = portNumber == null,
                supportingText = { Text(if (portNumber == null) "Må være et tall mellom 1 og 65535" else "Normalt 5900") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(user, { user = it }, field, label = { Text("Brukernavn (valgfritt)") }, singleLine = true, keyboardOptions = plain,
                supportingText = { Text("Trengs bare når serveren bruker Linux-brukere, som på Raspberry Pi OS") })
            OutlinedTextField(password, { password = it }, field, label = { Text("Passord") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton({ show = !show }) {
                        Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (show) "Skjul passord" else "Vis passord")
                    }
                })
            Row(
                field.toggleable(hideCursor, role = Role.Switch) { hideCursor = it }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Skjul appens musepeker")
                    Text("Slå på hvis du ser to pekere på denne maskinen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(hideCursor, null)
            }
            Button(
                {
                    val h = host.trim()
                    vm.saveDevice(device.copy(name = name.trim().ifEmpty { h }, host = h, port = portNumber ?: 5900, username = user.trim(), password = password, hideCursor = hideCursor))
                },
                field, enabled = host.isNotBlank() && portNumber != null,
            ) { Text("Lagre") }
            if (!isNew) TextButton({ confirmDelete = true }, field) { Text("Slett enhet", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.padding(8.dp))
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Slette ${device.name}?") },
        text = { Text("Adressen og passordet fjernes fra telefonen. Maskinen påvirkes ikke.") },
        confirmButton = { TextButton({ vm.deleteDevice(device.id) }) { Text("Slett") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Avbryt") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val changelog = remember { context.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() } }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Om KileVNC") },
            navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Tilbake") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            val head = MaterialTheme.typography.titleMedium
            Text("Versjon ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            UpdateSection(vm)
            Text("Sikkerhetskopi", style = head)
            BackupSection(vm)
            Text("Bildekvalitet", style = head)
            Text("Velges under «Mer» når du er tilkoblet, og huskes for hver maskin.\n«Skarp» viser hver piksel riktig. «Balansert» og «Lav» forenkler bildet og er raskere når det er foto eller video på skjermen. Er det mest tekst, kan «Skarp» være raskest, særlig mot Raspberry Pi.")
            Text("Berøring", style = head)
            Text("Trykk: venstreklikk der du trykker\nHold inne, eller trykk med to fingre: høyreklikk\nDra: dra med venstre knapp nede\nTo fingre: rull, eller flytt utsnittet når du har zoomet\nKlyp: zoom")
            Text("Styreplate", style = head)
            Text("Dra: flytt pekeren. Raske sveip flytter den lenger. Farten stiller du under «Mer»\nTrykk: klikk der pekeren står\nTrykk, og dra med en gang: dra med venstre knapp nede\nTo fingre: rull")
            Text("Musepanel", style = head)
            Text("«Mus» viser et flytende panel med venstre knapp, rullehjul og høyre knapp. Flytt pekeren med én finger på skjermen.\nHold «Venstre» og dra på skjermen med en annen finger for å merke eller flytte.\nHjulet: trykk på en pil, hold den inne, eller dra opp og ned.\nTrykk på Ctrl eller Shift på panelet for å låse tasten og merke flere enkeltting, og trykk igjen når du er ferdig. Du kan også holde den inne mens du klikker.\nDra i feltet med prikkene for å flytte panelet.")
            Text("Utklippstavle", style = head)
            Text("Tekst du kopierer på maskinen, havner på telefonen mens du styrer den. «Lim inn» sender telefonens utklippstavle til maskinen og limer inn. Hold knappen inne for å kopiere, lime inn i terminal, skrive inn som tastetrykk eller slå av automatisk henting.\n«Skriv inn som tastetrykk» virker også der det ikke går an å lime inn, f.eks. på en innloggingsskjerm. På Linux kan det å merke tekst telle som kopiering.")
            Text("Sikkerhet", style = head)
            Text("Hengelås i verktøylinjen betyr at hele økten er kryptert (RSA-AES). Uten hengelås går bildet, utklippstavlen og det du skriver ukryptert, så bruk VPN utenfor hjemmenettet.")
            Text("Endringslogg", style = head)
            Text(changelog.substringAfter("\n## ", "").let { "## $it" }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun UpdateSection(vm: AppViewModel) {
    val context = LocalContext.current
    when (val u = vm.update) {
        is UpdateState.Idle -> Button({ vm.checkForUpdate(manual = true) }) { Text("Se etter oppdatering") }
        is UpdateState.Checking -> Text("Sjekker …")
        is UpdateState.UpToDate -> Text("Du har nyeste versjon")
        is UpdateState.Available -> {
            Text("Versjon ${u.release.version} er klar", style = MaterialTheme.typography.titleMedium)
            if (u.release.notes.isNotEmpty()) Text(u.release.notes, style = MaterialTheme.typography.bodySmall)
            Button({
                if (vm.canInstall) vm.installUpdate()
                else {
                    Toast.makeText(context, "Slå på tillatelsen, gå tilbake og trykk «Oppdater» igjen", Toast.LENGTH_LONG).show()
                    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                }
            }) { Text("Oppdater") }
        }
        is UpdateState.Downloading -> {
            Text("Laster ned ${u.release.version} …")
            LinearProgressIndicator({ u.progress }, Modifier.fillMaxWidth())
        }
        is UpdateState.Installing -> Text("Installerer ${u.release.version}. Appen lukkes, så du må åpne den igjen etterpå.")
        is UpdateState.Failed -> {
            Text(u.message, color = MaterialTheme.colorScheme.error)
            Button({ vm.checkForUpdate(manual = true) }) { Text("Prøv igjen") }
        }
    }
}

@Composable
private fun BackupSection(vm: AppViewModel) {
    var askExport by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let(vm::exportTo) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::readImport) }
    Text("Lagrer maskinene med passord i en kryptert fil, så du kan hente dem på en annen enhet eller etter ny installasjon.")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button({ vm.backupMessage = null; askExport = true }, enabled = vm.devices.isNotEmpty() && !vm.backupBusy) { Text("Lagre kopi") }
        OutlinedButton({ vm.backupMessage = null; open.launch(arrayOf("*/*")) }, enabled = !vm.backupBusy) { Text("Hent kopi") }
    }
    if (vm.backupBusy) Text("Jobber …") else vm.backupMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

    if (askExport) PasswordDialog(
        "Passord for kopien", "Du trenger dette passordet for å hente kopien. Det lagres ikke, og kan ikke gjenopprettes.", repeat = true, message = null, busy = false,
        onCancel = { askExport = false },
    ) { vm.exportPassword = it; askExport = false; create.launch("KileVNC-maskiner.kilevnc") }
    if (vm.pendingImport != null) PasswordDialog(
        "Hent sikkerhetskopi", "Skriv passordet du valgte da kopien ble laget. Maskiner som finnes fra før, blir erstattet.", repeat = false, vm.backupMessage, vm.backupBusy,
        onCancel = { vm.pendingImport = null; vm.backupMessage = null },
    ) { vm.backupMessage = null; vm.finishImport(it) }
}

@Composable
private fun PasswordDialog(
    title: String, text: String, repeat: Boolean, message: String?, busy: Boolean, onCancel: () -> Unit, onDone: (String) -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                OutlinedTextField(first, { first = it }, label = { Text(if (repeat) "Passord (minst 8 tegn)" else "Passord for kopien") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = options)
                if (repeat) OutlinedTextField(second, { second = it }, label = { Text("Gjenta passordet") }, singleLine = true,
                    isError = second.isNotEmpty() && second != first, visualTransformation = PasswordVisualTransformation(), keyboardOptions = options)
                if (busy) Text("Jobber …") else if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({ onDone(first) }, enabled = !busy && if (repeat) first.length >= 8 && first == second else first.isNotEmpty()) { Text(if (repeat) "Velg hvor" else "Hent") }
        },
        dismissButton = { TextButton(onCancel) { Text("Avbryt") } },
    )
}
