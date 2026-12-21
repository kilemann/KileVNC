package no.kilemann.kilevnc.data

import android.app.Application
import androidx.compose.runtime.getValue
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import no.kilemann.kilevnc.rfb.Probe
import no.kilemann.kilevnc.rfb.ProbeResult
import no.kilemann.kilevnc.rfb.RfbConfig
import java.util.concurrent.Executors

sealed interface Screen {
    data object Devices : Screen
    data object Info : Screen
    data class Edit(val device: Device, val isNew: Boolean) : Screen
    data object Grid : Screen
    /** [fromGrid] avgjør hvor tilbake-knappen går. */
    data class Remote(val id: String, val fromGrid: Boolean) : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = DeviceStore(app)
    private val settings = app.getSharedPreferences("valg", 0)

    val devices = mutableStateListOf<Device>().apply { addAll(store.load()) }
    val sessions = mutableStateListOf<Session>()
    var selected by mutableStateOf(emptySet<String>())
        private set
    var screen by mutableStateOf<Screen>(Screen.Devices)
        private set
    var trackpad by mutableStateOf(settings.getBoolean("styreplate", false))
        private set
    /** Navnet på det som kobles fra, mens brukeren blir spurt. */
    var confirmDisconnect by mutableStateOf<String?>(null)
        private set
    var autoCopy by mutableStateOf(settings.getBoolean("hent-utklipp", true))
        private set
    private var visible = false

    /** Status per enhet i listen. Mangler mens første sjekk pågår. */
    val status = mutableStateMapOf<String, ProbeResult>()
    var checking by mutableStateOf(false)
        private set
    private val main = Handler(Looper.getMainLooper())
    private val prober = Executors.newFixedThreadPool(4) { r -> Thread(r, "statussjekk").apply { isDaemon = true } }
    private var round = 0
    private var pending = 0
    private val nextRound = Runnable { checkAll() }

    /**
     * Sjekker alle enhetene, og igjen hvert 30. sekund så lenge listen vises. Maskiner med feil passord eller ny
     * nøkkel sjekkes bare når du trykker på knappen, så serveren ikke stenger deg ute etter flere feil.
     */
    fun checkAll(manual: Boolean = false) {
        main.removeCallbacks(nextRound)
        if (!visible || screen != Screen.Devices || devices.isEmpty()) return
        val r = ++round
        val list = devices.filter { manual || (status[it.id] != ProbeResult.WrongPassword && status[it.id] != ProbeResult.KeyChanged) }
        if (manual) list.forEach { status.remove(it.id) }
        pending = list.size
        if (pending == 0) { main.postDelayed(nextRound, 30_000); return }
        checking = true
        list.forEach { d ->
            prober.execute {
                val res = Probe.check(RfbConfig(d.host, d.port, d.username, d.password, trustKey = { key -> d.serverKey == null || d.serverKey == key }))
                main.post {
                    if (r != round) return@post
                    status[d.id] = res
                    if (--pending == 0) { checking = false; main.postDelayed(nextRound, 30_000) }
                }
            }
        }
    }

    private fun stopChecking() { main.removeCallbacks(nextRound); round++; checking = false }

    fun session(id: String) = sessions.firstOrNull { it.device.id == id }
    fun toggleSelected(id: String) { selected = if (id in selected) selected - id else selected + id }
    var pointerSpeed by mutableStateOf(settings.getFloat("pekerfart", 1f))
        private set

    fun changePointerSpeed(v: Float) { pointerSpeed = v; settings.edit().putFloat("pekerfart", v).apply() }

    var mousePad by mutableStateOf(settings.getBoolean("musepanel", false))
        private set
    /** Plasseringen til musepanelet som andel av ledig plass. */
    var padX = settings.getFloat("musepanel-x", 1f)
        private set
    var padY = settings.getFloat("musepanel-y", 1f)
        private set

    /** Panelet klikker der pekeren står, så skjermen brukes som styreplate mens det er framme. */
    fun toggleMousePad() {
        val e = settings.edit()
        if (!mousePad) { e.putBoolean("styreplate-uten-panel", trackpad); trackpad = true }
        else trackpad = settings.getBoolean("styreplate-uten-panel", trackpad)
        mousePad = !mousePad
        e.putBoolean("musepanel", mousePad).putBoolean("styreplate", trackpad).apply()
    }

    fun movePad(x: Float, y: Float) { padX = x; padY = y; settings.edit().putFloat("musepanel-x", x).putFloat("musepanel-y", y).apply() }

    fun toggleTrackpad() { trackpad = !trackpad; settings.edit().putBoolean("styreplate", trackpad).apply() }

    fun toggleAutoCopy() { autoCopy = !autoCopy; settings.edit().putBoolean("hent-utklipp", autoCopy).apply() }

    fun go(s: Screen) { screen = s; applyRates(); if (s == Screen.Devices) checkAll() else stopChecking() }

    fun openOne(id: String) { keepOnly(setOf(id)); go(Screen.Remote(id, fromGrid = false)) }
    fun openSelected() { keepOnly(selected); go(Screen.Grid) }

    fun back() = when (val s = screen) {
        is Screen.Remote -> if (s.fromGrid) go(Screen.Grid) else disconnectAll()
        is Screen.Grid -> disconnectAll()
        else -> go(Screen.Devices)
    }

    /** Som [back], men spør først hvis det bryter en tilkobling som virker. */
    fun requestBack() {
        val s = screen
        val leaves = s is Screen.Grid || (s is Screen.Remote && !s.fromGrid)
        if (leaves && sessions.any { it.phase == Phase.CONNECTED })
            confirmDisconnect = sessions.singleOrNull()?.device?.name ?: "alle ${sessions.size} skjermene"
        else back()
    }

    fun answerDisconnect(yes: Boolean) { confirmDisconnect = null; if (yes) back() }

    private fun disconnectAll() { keepOnly(emptySet()); go(Screen.Devices) }

    private fun keepOnly(ids: Set<String>) {
        sessions.filter { it.device.id !in ids }.forEach { it.close(); sessions.remove(it) }
        devices.filter { it.id in ids && session(it.id) == null }.forEach { d ->
            sessions.add(Session(d, ::rememberKey).also { it.connect() })
        }
    }

    private fun rememberKey(id: String, key: String) {
        val i = devices.indexOfFirst { it.id == id }
        if (i >= 0) { devices[i] = devices[i].copy(serverKey = key); store.save(devices) }
    }

    fun saveDevice(d: Device) {
        val i = devices.indexOfFirst { it.id == d.id }
        if (i >= 0) {
            val old = devices[i]
            // Ny adresse er en ny maskin, så den gamle nøkkelen gjelder ikke lenger
            devices[i] = if (old.host != d.host || old.port != d.port) d.copy(serverKey = null) else d
            status.remove(d.id) // Nytt passord eller ny adresse skal sjekkes på nytt
        } else devices.add(d)
        store.save(devices)
        go(Screen.Devices)
    }

    fun deleteDevice(id: String) {
        devices.removeAll { it.id == id }
        selected = selected - id
        store.save(devices)
        go(Screen.Devices)
    }

    fun setVisible(v: Boolean) { visible = v; applyRates(); if (v) checkAll() else stopChecking() }

    /** Full fart på skjermen du betjener, 2 bilder/s i rutenettet, og ingenting når det ikke vises. */
    private fun applyRates() {
        val s = screen
        sessions.forEach {
            it.setRate(when {
                !visible -> null
                s is Screen.Remote -> if (it.device.id == s.id) 0L else null
                s is Screen.Grid -> 500L
                else -> null
            })
        }
    }

    override fun onCleared() { stopChecking(); prober.shutdownNow(); sessions.forEach { it.close() } }
}
