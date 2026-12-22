package no.kilemann.kilevnc.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.CopyOnWriteArraySet
import no.kilemann.kilevnc.rfb.Button
import no.kilemann.kilevnc.rfb.CursorImage
import no.kilemann.kilevnc.rfb.Framebuffer
import no.kilemann.kilevnc.rfb.JpegDecoder
import no.kilemann.kilevnc.rfb.Keysym
import no.kilemann.kilevnc.rfb.Quality
import no.kilemann.kilevnc.rfb.RfbClient
import no.kilemann.kilevnc.rfb.RfbConfig
import no.kilemann.kilevnc.rfb.RfbException
import no.kilemann.kilevnc.rfb.RfbListener
import no.kilemann.kilevnc.rfb.SecurityType

enum class Phase { CONNECTING, CONNECTED, WAITING, FAILED }

/** Én tilkobling til én enhet, med automatisk ny tilkobling ved brudd. Metodene kalles fra UI-tråden. */
class Session(device: Device, private val onServerKey: (id: String, key: String) -> Unit) {
    var device = device
        private set

    // Vises i Compose
    var phase by mutableStateOf(Phase.CONNECTING)
        private set
    var message by mutableStateOf("")
        private set
    var encrypted by mutableStateOf(false)
        private set
    /** Satt når serveren viser en annen nøkkel enn sist. Brukeren må godta den. */
    var changedKey by mutableStateOf<String?>(null)
        private set
    /** Ctrl, Alt osv. som er låst til neste tastetrykk. */
    var modifiers by mutableStateOf(emptySet<Int>())
        private set

    var quality by mutableStateOf(device.quality)
        private set

    fun changeQuality(q: Quality) {
        quality = q
        device = device.copy(quality = q)
        client?.changeEncodings(q.encodings)
    }

    // Leses av tegneflatene
    @Volatile var bitmap: Bitmap? = null
        private set
    @Volatile var cursor: CursorImage? = null
        private set
    @Volatile var pointerX = 0
        private set
    @Volatile var pointerY = 0
        private set
    val viewers = CopyOnWriteArraySet<() -> Unit>()
    /** Får midten av det lille området som endret seg rett etter et tastetrykk, altså der teksten havner. */
    @Volatile var onTyped: ((x: Int, y: Int) -> Unit)? = null
    @Volatile private var lastKey = 0L
    /** Får tekst som kopieres på maskinen mens denne økten styres. Kalles på UI-tråden. */
    var onClipboard: ((String) -> Unit)? = null
    /** Serveren kan sende gammel tekst rett etter tilkobling. Den skal ikke overskrive det du har kopiert på telefonen. */
    private var touched = false
    private var lastSent: String? = null

    private val main = Handler(Looper.getMainLooper())
    private var client: RfbClient? = null
    private var attempt = 0
    private var closed = false
    private var paused = false
    private var minInterval = 0L
    private val controlled get() = !paused && minInterval == 0L
    private val retry = Runnable { connect() }

    fun connect() {
        main.removeCallbacks(retry)
        if (closed) return
        client?.close()
        phase = Phase.CONNECTING
        message = "Kobler til …"
        touched = false
        sentButtons = 0
        val d = device
        val listener = Listener()
        val c = RfbClient(
            RfbConfig(d.host, d.port, d.username, d.password, trustKey = { key ->
                val known = d.serverKey
                if (known == null) main.post { remember(key) }
                else if (known != key) main.post { if (listener.client === client) changedKey = key }
                known == null || known == key
            }, encodings = quality.encodings, jpeg = AndroidJpeg),
            listener,
        )
        listener.client = c
        client = c
        c.minIntervalMs = minInterval
        c.setPaused(paused)
        c.start()
    }

    /** Brukeren ber om nytt forsøk. */
    fun retryNow() { attempt = 0; connect() }

    fun acceptChangedKey() {
        changedKey?.let { remember(it) }
        changedKey = null
        retryNow()
    }

    private fun remember(key: String) {
        device = device.copy(serverKey = key)
        onServerKey(device.id, key)
    }

    fun close() {
        closed = true
        main.removeCallbacks(retry)
        client?.close()
        client = null
        bitmap = null
        viewers.clear()
    }

    /** [intervalMs] begrenser bildefrekvensen; null stopper bildestrømmen helt. */
    fun setRate(intervalMs: Long?) {
        paused = intervalMs == null
        if (paused) main.removeCallbacks(retry)
        minInterval = intervalMs ?: minInterval
        client?.let { it.minIntervalMs = minInterval; it.setPaused(paused); if (!paused) it.wake() }
        if (!paused && phase == Phase.WAITING) retryNow()
    }

    // ---- Betjening ----

    fun pointer(x: Int, y: Int, buttons: Int) {
        val b = bitmap ?: return
        pointerX = x.coerceIn(0, b.width - 1)
        pointerY = y.coerceIn(0, b.height - 1)
        val all = buttons or heldButtons
        if (all != 0) touched = true
        // Låst Ctrl eller Shift holdes nede gjennom klikket, så man kan merke flere ting. De forblir låst
        if (all != 0 && sentButtons == 0) { clickModifiers = modifiers; clickModifiers.forEach { client?.key(it, true) } }
        client?.pointer(pointerX, pointerY, all)
        if (all == 0 && sentButtons != 0) clickModifiers.forEach { client?.key(it, false) }
        sentButtons = all
        changed()
    }

    private var sentButtons = 0
    private var clickModifiers = emptySet<Int>()
    /** Knapper som holdes nede på musepanelet. De gjelder også mens en annen finger flytter pekeren. */
    var heldButtons = 0
        private set

    fun holdButton(button: Int, down: Boolean) {
        heldButtons = if (down) heldButtons or button else heldButtons and button.inv()
        pointer(pointerX, pointerY, 0)
    }

    fun click(button: Int = Button.LEFT) {
        pointer(pointerX, pointerY, 0)
        pointer(pointerX, pointerY, button)
        pointer(pointerX, pointerY, 0)
    }

    fun key(keysym: Int, down: Boolean) { lastKey = SystemClock.uptimeMillis(); touched = true; client?.key(keysym, down) }

    /** Trykker en tast sammen med eventuelle låste Ctrl/Alt/Shift, og slipper dem etterpå. */
    fun type(keysym: Int) {
        val mods = modifiers
        mods.forEach { key(it, true) }
        key(keysym, true)
        key(keysym, false)
        mods.forEach { key(it, false) }
        if (mods.isNotEmpty()) modifiers = emptySet()
    }

    /** Legger teksten på maskinens utklippstavle. Returnerer false hvis enkelte tegn kan gå tapt. */
    fun sendClipboard(text: String): Boolean {
        val c = client ?: return true
        lastSent = text
        c.sendClipboard(text)
        return c.clipboardUtf8 || text.all { it.code <= 0xFF }
    }

    val pasteUnreliable get() = client?.pasteUnreliable == true

    /** Skriver teksten bokstav for bokstav, uten låst Ctrl eller Alt. */
    fun typeClipboard(text: String) {
        modifiers = emptySet()
        typeText(text.replace("\r\n", "\n"))
    }

    /** F.eks. Ctrl+V: holder [mods] nede mens [keysym] trykkes. */
    fun shortcut(keysym: Int, vararg mods: Int) {
        mods.forEach { key(it, true) }
        key(keysym, true)
        key(keysym, false)
        mods.reversed().forEach { key(it, false) }
    }

    fun typeText(text: CharSequence) {
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            type(Keysym.ofChar(cp))
            i += Character.charCount(cp)
        }
    }

    fun toggleModifier(keysym: Int) {
        modifiers = if (keysym in modifiers) modifiers - keysym else modifiers + keysym
    }

    private fun changed() = viewers.forEach { it() }

    /** Kalles fra nettverkstråden. Svar fra en gammel tilkobling ignoreres. */
    private inner class Listener : RfbListener {
        @Volatile var client: RfbClient? = null
        private fun ui(block: () -> Unit) { main.post { if (!closed && client === this@Session.client) block() } }

        override fun onConnected(name: String, securityType: Int) = ui {
            attempt = 0
            phase = Phase.CONNECTED
            message = ""
            encrypted = SecurityType.encryptsSession(securityType)
        }

        override fun onFramebuffer(fb: Framebuffer) {
            bitmap = Bitmap.createBitmap(fb.width, fb.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Framebuffer.OPAQUE) }
            pointerX = fb.width / 2
            pointerY = fb.height / 2
            changed()
        }

        override fun onDamage(fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {
            val b = bitmap ?: return
            if (b.width != fb.width || b.height != fb.height) return
            // Samme tråd som dekoderen skriver på, så piksellåsen er ikke nødvendig her
            b.setPixels(fb.pixels, y * fb.width + x, fb.width, x, y, w, h)
            // Store endringer er vinduer og rulling, ikke tekst
            if (h <= 120 && w <= fb.width / 2 && SystemClock.uptimeMillis() - lastKey < 500) onTyped?.invoke(x + w / 2, y + h / 2)
            changed()
        }

        override fun onCursor(cursor: CursorImage?) { this@Session.cursor = cursor; changed() }
        override fun onPointerPos(x: Int, y: Int) { pointerX = x; pointerY = y; changed() }

        override fun onClipboard(text: String) = ui {
            // x11vnc kan sende tilbake det vi nettopp la inn
            if (controlled && touched && text != lastSent) { lastSent = null; this@Session.onClipboard?.invoke(text) }
        }

        override fun onClosed(error: RfbException?) = ui {
            val e = error ?: return@ui
            message = e.message ?: "Ukjent feil"
            if (e.retry) {
                phase = Phase.WAITING
                val delay = DELAYS[minOf(attempt++, DELAYS.size - 1)]
                if (!paused) main.postDelayed(retry, delay)
            } else {
                phase = Phase.FAILED
            }
        }
    }

    private companion object { val DELAYS = longArrayOf(1_000, 3_000, 10_000, 30_000) }
}

private object AndroidJpeg : JpegDecoder {
    override fun decode(data: ByteArray, length: Int, w: Int, h: Int): IntArray? {
        val b = BitmapFactory.decodeByteArray(data, 0, length) ?: return null
        if (b.width != w || b.height != h) return null
        return IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h); b.recycle() }
    }
}
