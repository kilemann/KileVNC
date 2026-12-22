package no.kilemann.kilevnc.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.SwipeRight
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Locale
import no.kilemann.kilevnc.data.AppViewModel
import no.kilemann.kilevnc.data.Phase
import no.kilemann.kilevnc.data.Screen
import no.kilemann.kilevnc.data.Session
import no.kilemann.kilevnc.rfb.Keysym
import no.kilemann.kilevnc.rfb.Quality

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GridScreen(vm: AppViewModel) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("${vm.sessions.size} skjermer") },
            navigationIcon = { IconButton({ vm.requestBack() }) { Icon(Icons.Filled.LinkOff, "Koble fra") } },
        )
    }) { pad ->
        LazyVerticalGrid(
            GridCells.Adaptive(300.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(vm.sessions, key = { it.device.id }) { s ->
                Column(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { vm.go(Screen.Remote(s.device.id, fromGrid = true)) },
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        AndroidView({ RemoteView(it, s, interactive = false) }, Modifier.fillMaxSize())
                        StatusOverlay(s, compact = true)
                    }
                    Text(s.device.name, Modifier.padding(12.dp, 8.dp), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

private val BAR = 56.dp
private val KEYS = 48.dp

@Composable
fun RemoteScreen(vm: AppViewModel, session: Session) {
    HideSystemBars()
    var view by remember { mutableStateOf<RemoteView?>(null) }
    val context = LocalContext.current
    DisposableEffect(session) {
        session.onClipboard = { text -> if (vm.autoCopy) context.clipboard().setPrimaryClip(ClipData.newPlainText("KileVNC", text)) }
        onDispose { session.onClipboard = null }
    }
    var showKeys by rememberSaveable { mutableStateOf(false) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout)) {
        // Liggende telefon og nettbrett har plass til alt på én linje, og trenger høyden mest
        val wide = maxWidth >= 600.dp
        val bars = if (wide) KEYS else if (showKeys) BAR + KEYS else BAR
        val full = with(LocalDensity.current) { (maxHeight - bars).roundToPx() }
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    { RemoteFrame(it, session, vm::movePad).also { f -> f.padX = vm.padX; f.padY = vm.padY; view = f.remote } }, Modifier.fillMaxSize(),
                    update = {
                        it.padVisible = vm.mousePad
                        it.showModifiers(session.modifiers)
                        it.remote.fullHeight = full
                        it.remote.trackpad = vm.trackpad
                        it.remote.speed = vm.pointerSpeed
                        it.remote.invalidate()
                    },
                )
                StatusOverlay(session, compact = false)
            }
            val toggleKeyboard = { if (keyboardOpen) view?.hideKeyboard() else view?.showKeyboard(); Unit }
            val main = @Composable { each: Modifier, beside: Boolean ->
                Action(Icons.Filled.Mouse, "Mus", each, on = vm.mousePad, beside = beside, onClick = vm::toggleMousePad)
                Action(if (keyboardOpen) Icons.Filled.KeyboardHide else Icons.Filled.Keyboard, "Tastatur", each, on = keyboardOpen, beside = beside, onClick = toggleKeyboard)
                PasteAction(vm, session, each, beside)
            }
            // Tastene brukes sjelden, så de vises bare sammen med tastaturet eller når de er slått på under «Mer»
            val keysVisible = showKeys || keyboardOpen
            val extra = @Composable { item: MenuItem ->
                item("Tilpass til skjermen", Icons.Filled.FitScreen) { view?.fitScreen() }
                item(if (showKeys) "Skjul taster" else "Vis taster", Icons.Filled.KeyboardCommandKey) { showKeys = !showKeys }
            }
            if (wide) Row(
                Modifier.fillMaxWidth().height(KEYS).background(MaterialTheme.colorScheme.surfaceContainer),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                main(Modifier.width(108.dp), true)
                if (keysVisible) {
                    VerticalDivider(Modifier.padding(horizontal = 4.dp, vertical = 10.dp))
                    Keys(session, Modifier.weight(1f))
                    VerticalDivider(Modifier.padding(horizontal = 4.dp, vertical = 10.dp))
                } else Spacer(Modifier.weight(1f))
                LockIcon(session)
                MoreAction(vm, session, Modifier.width(108.dp), beside = true, extra)
            } else {
                if (keysVisible) Keys(session, Modifier.fillMaxWidth().height(KEYS).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                Row(
                    Modifier.fillMaxWidth().height(BAR).background(MaterialTheme.colorScheme.surfaceContainer),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    main(Modifier.weight(1f), false)
                    LockIcon(session)
                    MoreAction(vm, session, Modifier.weight(1f), beside = false, extra)
                }
            }
        }
    }
}

@Composable
private fun HideSystemBars() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun StatusOverlay(s: Session, compact: Boolean) {
    if (s.phase == Phase.CONNECTED) return
    Column(
        Modifier.fillMaxSize().background(Color(0xB0000000)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (s.phase == Phase.CONNECTING) CircularProgressIndicator()
        Text(s.message, color = Color.White, textAlign = TextAlign.Center,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge)
        if (s.phase == Phase.WAITING) Text("Prøver igjen automatisk", color = Color(0xFFB4C2C4), style = MaterialTheme.typography.bodySmall)
        if (!compact && s.phase != Phase.CONNECTING) {
            if (s.changedKey != null) Button(s::acceptChangedKey) { Text("Godta ny nøkkel") }
            else Button(s::retryNow) { Text("Prøv igjen") }
        }
    }
}

@Composable
private fun LockIcon(s: Session) {
    if (s.encrypted) Icon(Icons.Filled.Lock, "Kryptert økt", Modifier.padding(horizontal = 4.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
}

private typealias MenuItem = @Composable (text: String, icon: ImageVector, onClick: () -> Unit) -> Unit

/** Enter midt i teksten kan sende en halvferdig melding, så det skal være et bevisst valg. */
@Composable
private fun MultilineDialog(onType: () -> Unit, onPaste: () -> Unit, onCancel: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Teksten har flere linjer") },
    text = { Text("«Skriv inn» virker i alle programmer, men trykker Enter for hvert linjeskift. I en chat kan det sende meldingen for tidlig.\n\nCtrl+V limer inn alt på én gang, men virker ikke i f.eks. LibreOffice på denne maskinen.") },
    confirmButton = { TextButton(onType) { Text("Skriv inn") } },
    dismissButton = { TextButton(onPaste) { Text("Ctrl+V") } },
)

/** Det som brukes sjelden: styring, pekerfart og frakobling. [extra] legger til valg som hører til skjermbildet. */
@Composable
private fun MoreAction(vm: AppViewModel, s: Session, modifier: Modifier, beside: Boolean, extra: @Composable (MenuItem) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val item: MenuItem = { text, icon, onClick ->
        DropdownMenuItem({ Text(text) }, { open = false; onClick() }, leadingIcon = { Icon(icon, null) })
    }
    Box(modifier) {
        Action(Icons.Filled.MoreVert, "Mer", Modifier.fillMaxWidth(), beside = beside) { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun mode(text: String, icon: ImageVector, trackpad: Boolean) = DropdownMenuItem(
                { Text(text) }, { if (vm.trackpad != trackpad) vm.toggleTrackpad() }, leadingIcon = { Icon(icon, null) },
                trailingIcon = { if (vm.trackpad == trackpad) Icon(Icons.Filled.Check, "Valgt") },
            )
            val others = vm.otherDevices()
            if (others.isNotEmpty()) {
                others.forEach { d -> item("Bytt til ${d.name}", Icons.Filled.DesktopWindows) { vm.switchTo(d.id) } }
                HorizontalDivider()
            }
            mode("Berøring: klikk der du trykker", Icons.Filled.TouchApp, false)
            mode("Styreplate: dra for å flytte pekeren", Icons.Filled.SwipeRight, true)
            if (vm.trackpad) Column(Modifier.width(300.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Pekerfart: " + "%.2f".format(Locale.forLanguageTag("nb"), vm.pointerSpeed).trimEnd('0').trimEnd(',') + " ×")
                Slider(
                    vm.pointerSpeed, vm::changePointerSpeed, Modifier.semantics { contentDescription = "Pekerfart" },
                    valueRange = 0.5f..4f, steps = 13, // Hakk på 0,25
                )
            }
            HorizontalDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Bildekvalitet")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((q, name) in listOf(Quality.SHARP to "Skarp", Quality.BALANCED to "Balansert", Quality.LOW to "Lav"))
                        FilterChip(s.quality == q, { vm.changeQuality(s, q) }, { Text(name) })
                }
            }
            HorizontalDivider()
            extra(item)
            if ((vm.screen as? Screen.Remote)?.fromGrid == true) item("Oversikt", Icons.Filled.GridView) { vm.requestBack() }
            else DropdownMenuItem(
                { Text("Koble fra", color = MaterialTheme.colorScheme.error) }, { open = false; vm.requestBack() },
                leadingIcon = { Icon(Icons.Filled.LinkOff, null, tint = MaterialTheme.colorScheme.error) },
            )
        }
    }
}

private fun Context.clipboard() = getSystemService(ClipboardManager::class.java)

/** Trykk limer inn. Hold inne for resten av utklippsvalgene. */
@Composable
private fun PasteAction(vm: AppViewModel, s: Session, modifier: Modifier, beside: Boolean) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var multiline by remember { mutableStateOf<String?>(null) }

    /** Telefonens utklippstavle leses bare når du velger et av disse punktene. */
    fun send(limit: Int = 500_000, transfer: (String) -> Boolean = s::sendClipboard, then: () -> Unit = {}) {
        val text = context.clipboard().primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        val problem = when {
            text.isEmpty() -> "Det er ingen tekst på utklippstavlen"
            text.length > limit -> "Teksten er for lang til å sendes"
            else -> { val all = transfer(text); then(); if (all) null else "Serveren støtter kanskje ikke alle tegnene, f.eks. €" }
        }
        if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
    }

    multiline?.let { text ->
        MultilineDialog(
            onType = { multiline = null; s.typeClipboard(text) },
            onPaste = { multiline = null; s.shortcut('v'.code, Keysym.CTRL) },
            onCancel = { multiline = null },
        )
    }
    Box(modifier) {
        Action(Icons.Filled.ContentPaste, "Lim inn", Modifier.fillMaxWidth(), beside = beside, onLongClick = { open = true }) {
            send(transfer = { text ->
                val all = s.sendClipboard(text)
                when {
                    !s.pasteUnreliable || text.length > 2_000 -> s.shortcut('v'.code, Keysym.CTRL)
                    '\n' in text || '\t' in text -> multiline = text
                    else -> s.typeClipboard(text)
                }
                all
            })
        }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, { open = false; action() })
            item("Kopier (Ctrl+C)") { s.shortcut('c'.code, Keysym.CTRL) }
            item("Lim inn i terminal (Ctrl+Shift+V)") { send { s.shortcut('V'.code, Keysym.CTRL, Keysym.SHIFT) } }
            item("Skriv inn som tastetrykk") { send(limit = 2_000, transfer = { s.typeClipboard(it); true }) }
            item("Send uten å lime inn") { send() }
            HorizontalDivider()
            DropdownMenuItem(
                { Text("Hent kopiert tekst automatisk") }, vm::toggleAutoCopy,
                trailingIcon = { if (vm.autoCopy) Icon(Icons.Filled.Check, "På") },
            )
        }
    }
}

/** Knapp i verktøylinjen. Teksten står under symbolet, eller ved siden av ([beside]) når linjen er lav og bred. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Action(
    icon: ImageVector, label: String, modifier: Modifier, on: Boolean = false, beside: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val area = modifier.fillMaxHeight().combinedClickable(
        role = Role.Button, onLongClickLabel = if (onLongClick != null) "Flere valg" else null, onLongClick = onLongClick, onClick = onClick,
    )
    val text = @Composable { style: TextStyle ->
        Text(label, color = color, style = style, letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (beside) Row(area, Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(icon, null, tint = color)
        text(MaterialTheme.typography.labelLarge)
    } else Column(area, Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(icon, null, tint = color)
        text(MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Keys(s: Session, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Key("Esc") { s.type(Keysym.ESCAPE) }
        Key("Tab") { s.type(Keysym.TAB) }
        ModifierKey("Ctrl", Keysym.CTRL, s)
        ModifierKey("Alt", Keysym.ALT, s)
        ModifierKey("Shift", Keysym.SHIFT, s)
        ModifierKey("Win", Keysym.SUPER, s)
        Key("←") { s.type(Keysym.LEFT) }
        Key("↑") { s.type(Keysym.UP) }
        Key("↓") { s.type(Keysym.DOWN) }
        Key("→") { s.type(Keysym.RIGHT) }
        MoreKeys(s)
    }
}

@Composable
private fun Key(label: String, onClick: () -> Unit) =
    TextButton(onClick, contentPadding = PaddingValues(10.dp, 8.dp)) { Text(label, color = MaterialTheme.colorScheme.onSurface) }

/** Låses til neste tastetrykk. Win-tasten alene sendes ved å trykke to ganger. */
@Composable
private fun ModifierKey(label: String, keysym: Int, s: Session) {
    val on = keysym in s.modifiers
    TextButton(
        {
            s.toggleModifier(keysym)
            if (on && keysym == Keysym.SUPER) s.type(keysym)
        },
        if (on) Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier,
        contentPadding = PaddingValues(10.dp, 8.dp),
    ) { Text(label, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun MoreKeys(s: Session) {
    var open by remember { mutableStateOf(false) }
    Box {
        Key("Flere") { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun item(label: String, action: () -> Unit) = DropdownMenuItem({ Text(label) }, { open = false; action() })
            item("Ctrl+Alt+Del") {
                s.key(Keysym.CTRL, true); s.key(Keysym.ALT, true)
                s.key(Keysym.DELETE, true); s.key(Keysym.DELETE, false)
                s.key(Keysym.ALT, false); s.key(Keysym.CTRL, false)
            }
            item("Delete") { s.type(Keysym.DELETE) }
            item("Home") { s.type(Keysym.HOME) }
            item("End") { s.type(Keysym.END) }
            item("Page Up") { s.type(Keysym.PAGE_UP) }
            item("Page Down") { s.type(Keysym.PAGE_DOWN) }
            for (n in 1..12) item("F$n") { s.type(Keysym.f(n)) }
        }
    }
}
