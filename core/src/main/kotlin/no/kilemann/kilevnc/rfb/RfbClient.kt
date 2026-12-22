package no.kilemann.kilevnc.rfb

import java.io.IOException
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

class RfbConfig(
    val host: String,
    val port: Int = 5900,
    val username: String = "",
    val password: String = "",
    /** Får fingeravtrykket til serverens nøkkel (bare RSA-AES). Returner false for å avbryte. */
    val trustKey: (String) -> Boolean = { true },
    val encodings: List<Int> = Encoding.PICTURE,
    /** Må være satt for at [Quality.BALANCED] og [Quality.LOW] skal kunne brukes. */
    val jpeg: JpegDecoder? = null,
    val securityTypes: List<Int> = SecurityType.PREFERRED,
    val connectTimeoutMs: Int = 8_000,
    /** Bare logg inn og koble fra igjen. Brukes for å se om maskinen er klar. */
    val probeOnly: Boolean = false,
    val silenceLimitMs: Long = 30_000,
)

/** Alle kall kommer fra klientens egen tråd, ikke UI-tråden. */
interface RfbListener {
    fun onConnected(name: String, securityType: Int) {}
    /** Kalles før første bilde og hver gang skjermen på maskinen endrer størrelse. */
    fun onFramebuffer(fb: Framebuffer) {}
    fun onDamage(fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {}
    fun onCursor(cursor: CursorImage?) {}
    fun onPointerPos(x: Int, y: Int) {}
    /** Noen har kopiert tekst på maskinen. */
    fun onClipboard(text: String) {}
    /** Kalles nøyaktig én gang. [error] er null når brukeren selv koblet fra. */
    fun onClosed(error: RfbException?) {}
}

/**
 * Egen RFB-klient (protokoll 3.3, 3.7 og 3.8) uten avhengigheter til Android.
 * Én lesetråd, og én skrivetråd som eier all sending og vakthunden.
 */
class RfbClient(private val config: RfbConfig, private val listener: RfbListener) {
    private val socket = Socket()
    private lateinit var inp: RfbInput
    private lateinit var out: OutputStream
    private lateinit var fb: Framebuffer
    private val writer = ScheduledThreadPoolExecutor(1) { r ->
        Thread(r, "rfb-skriv-${config.host}").apply { isDaemon = true }
    }.apply {
        executeExistingDelayedTasksAfterShutdownPolicy = false
        setRemoveOnCancelPolicy(true)
    }

    @Volatile private var userClosed = false
    @Volatile private var failure: RfbException? = null

    /** Minste tid mellom bildeoppdateringer. Brukes til å spare batteri i rutenettet. */
    @Volatile var minIntervalMs = 0L

    // Disse brukes bare på skrivetråden
    private var paused = false
    private var ready = false
    private var requestOut = false
    private var requestTimed = false
    private var lastRequest = 0L
    private var watchSince = 0L

    private var serverClipboard = 0
    private var serverUnsolicited = 0L
    private var offered: String? = null
    @Volatile private var serverName = ""

    /**
     * Sant for x11vnc: den svarer feil når et program spør hvilke formater som finnes på utklippstavlen. LibreOffice
     * og andre ser den da som tom, og Ctrl+V gjør ingenting. Tastetrykk virker alltid.
     */
    @Volatile var pasteUnreliable = false
        private set

    /** Sant når serveren sikkert tar imot alle tegn. Ellers er bare Latin-1 (inkludert æøå) trygt. */
    @Volatile var clipboardUtf8 = false
        private set

    private val raw = RawDecoder()
    private val hextile = HextileDecoder()
    private val zrle = ZrleDecoder()
    private val tight = TightDecoder(config.jpeg)

    fun start() {
        Thread({ run() }, "rfb-les-${config.host}").apply { isDaemon = true }.start()
    }

    fun close() {
        userClosed = true
        closeSocket()
    }

    private fun closeSocket() { try { socket.close() } catch (_: IOException) {} }

    private fun run() {
        var error: RfbException? = null
        try {
            connect()
            handshake()
            while (!config.probeOnly) message()
        } catch (e: Throwable) {
            if (!userClosed) error = failure ?: explain(e)
        } finally {
            closeSocket()
            writer.shutdownNow()
            zrle.close()
            tight.close()
            listener.onClosed(error)
        }
    }

    private fun explain(e: Throwable): RfbException = when (e) {
        is RfbException -> e
        is UnknownHostException -> RfbException("Finner ikke «${config.host}» på nettverket", cause = e, kind = RfbException.Kind.UNKNOWN_HOST)
        is SocketTimeoutException ->
            if (socket.isConnected) RfbException("${config.host}:${config.port} svarer, men ikke som en VNC-server", cause = e, kind = RfbException.Kind.NOT_VNC)
            else RfbException("Får ikke svar fra ${config.host}:${config.port}. Er maskinen på, og er du på samme nett eller VPN?", cause = e, kind = RfbException.Kind.NO_ANSWER)
        // «Connection refused» betyr at maskinen svarte. «Network is unreachable» kommer også som ConnectException
        is ConnectException ->
            if (e.message?.contains("refused", ignoreCase = true) == true) RfbException("${config.host}:${config.port} avviser tilkoblingen. Kjører VNC-serveren?", cause = e, kind = RfbException.Kind.REFUSED)
            else RfbException("Når ikke ${config.host} fra dette nettverket", cause = e, kind = RfbException.Kind.NO_ANSWER)
        is NoRouteToHostException -> RfbException("Når ikke ${config.host} fra dette nettverket", cause = e, kind = RfbException.Kind.NO_ANSWER)
        is OutOfMemoryError -> RfbException("Skjermbildet er for stort for minnet på enheten", retry = false, cause = e)
        is IOException -> RfbException("Mistet forbindelsen til ${config.host}", cause = e)
        else -> RfbException("Uventet feil: ${e.message ?: e.javaClass.simpleName}", cause = e)
    }

    // ---- Oppkobling ----

    private fun connect() {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(InetSocketAddress(config.host, config.port), config.connectTimeoutMs)
        socket.soTimeout = if (config.probeOnly) config.connectTimeoutMs else 20_000
        inp = RfbInput(socket.getInputStream())
        out = socket.getOutputStream()
    }

    private fun handshake() {
        val banner = String(inp.bytes(12), Charsets.ISO_8859_1)
        val m = Regex("RFB (\\d{3})\\.(\\d{3})\n").matchEntire(banner)
            ?: throw RfbException("${config.host}:${config.port} er ikke en VNC-server", retry = false, kind = RfbException.Kind.NOT_VNC)
        val major = m.groupValues[1].toInt()
        val minor = m.groupValues[2].toInt()
        val v = if (major > 3 || minor >= 8) 8 else if (minor == 7) 7 else 3
        out.write("RFB 003.00$v\n".toByteArray()); out.flush()

        val type: Int
        if (v == 3) {
            type = inp.i32()
            if (type == 0) refuse()
            if (type != SecurityType.NONE && type != SecurityType.VNC_AUTH) unsupported(listOf(type))
        } else {
            val n = inp.u8()
            if (n == 0) refuse()
            val offered = List(n) { inp.u8() }
            type = config.securityTypes.firstOrNull { it in offered } ?: unsupported(offered)
            Msg().u8(type).sendTo(out)
        }

        when (type) {
            SecurityType.NONE -> {}
            SecurityType.VNC_AUTH -> {
                val challenge = inp.bytes(16)
                out.write(VncAuth.response(config.password, challenge)); out.flush()
            }
            else -> out = Ra2(type).authenticate(inp, out, config.username, config.password, config.trustKey)
        }
        if (v == 8 || type != SecurityType.NONE) {
            val result = inp.i32()
            if (result != 0) {
                val reason = if (v == 8) try { inp.text(4096, "feilmelding") } catch (_: Exception) { "" } else ""
                throw RfbException("Innlogging feilet. Sjekk passordet." + if (reason.isBlank()) "" else " (Serveren sier: $reason)", retry = false, kind = RfbException.Kind.AUTH)
            }
        }

        Msg().u8(1).sendTo(out) // Delt økt: andre tilkoblede blir ikke kastet ut
        val w = inp.u16()
        val h = inp.u16()
        inp.skip(16) // Serverens pikselformat; vi ber om vårt eget
        val name = inp.text(64 * 1024, "maskinnavn")
        if (config.probeOnly) {
            // Innlogget. Koble fra uten å be om bilde, så store skjermer ikke koster minne
            listener.onConnected(name, type)
            userClosed = true
            return
        }
        serverName = name
        clipboardUtf8 = Clipboard.passesBytesThrough(name)
        pasteUnreliable = Clipboard.isX11vnc(name)

        Msg().u8(0).u8(0).u8(0).u8(0)
            .u8(32).u8(24).u8(0).u8(1)
            .u16(255).u16(255).u16(255)
            .u8(16).u8(8).u8(0)
            .u8(0).u8(0).u8(0).sendTo(out)
        sendEncodings()

        socket.soTimeout = 0 // Herfra passer vakthunden på
        listener.onConnected(name, type)
        resize(w, h)
        post {
            ready = true
            watchSince = now()
            if (sentEncodings !== encodings) sendEncodings() // Byttet mens vi koblet til
            request(full = true)
        }
        try {
            writer.scheduleWithFixedDelay({ guard { watchdog() } }, 10, 10, TimeUnit.SECONDS)
        } catch (_: RejectedExecutionException) {}
    }

    private fun refuse(): Nothing =
        throw RfbException("Serveren avviste tilkoblingen: ${inp.text(4096, "feilmelding")}")

    private fun unsupported(offered: List<Int>): Nothing = throw RfbException(
        "Serveren tilbyr bare innlogging vi ikke støtter ennå (${offered.joinToString { SecurityType.name(it) }}). " +
            "Slå på «VNC-passord» i VNC-serveren.", retry = false)

    // ---- Meldinger fra serveren ----

    private fun message() {
        when (val t = inp.u8()) {
            0 -> update()
            1 -> { inp.skip(3); inp.skip(inp.u16() * 6L) }
            2 -> {}
            3 -> cutText()
            else -> throw RfbException("Ukjent melding fra serveren (type $t)")
        }
    }

    private fun cutText() {
        inp.skip(3)
        val len = inp.i32()
        if (len >= 0) {
            if (len > Clipboard.MAX_BYTES) inp.skip(len.toLong())
            else Clipboard.decodeClassic(inp.bytes(len)).let { if (it.isNotEmpty()) listener.onClipboard(it) }
            return
        }
        val n = -len.toLong()
        if (n < 4 || n > 4L * Clipboard.MAX_BYTES) { inp.skip(n); return }
        val b = inp.bytes(n.toInt())
        val flags = java.nio.ByteBuffer.wrap(b).int
        when {
            flags and Clipboard.CAPS != 0 -> {
                val limit = if (flags and Clipboard.TEXT != 0 && n >= 8) java.nio.ByteBuffer.wrap(b, 4, 4).int else 0
                if (flags and Clipboard.TEXT != 0) { clipboardUtf8 = true; pasteUnreliable = flags and Clipboard.NOTIFY == 0 }
                post {
                    serverClipboard = flags
                    serverUnsolicited = limit.toLong() and 0xFFFFFFFFL
                    sendExtended(Clipboard.CAPS or Clipboard.REQUEST or Clipboard.PEEK or Clipboard.NOTIFY or Clipboard.PROVIDE or Clipboard.TEXT,
                        Msg().i32(Clipboard.MAX_BYTES).toByteArray())
                }
            }
            flags and Clipboard.PROVIDE != 0 ->
                if (flags and Clipboard.TEXT != 0) Clipboard.unpack(b, 4)?.let { if (it.isNotEmpty()) listener.onClipboard(it) }
            flags and Clipboard.NOTIFY != 0 ->
                if (flags and Clipboard.TEXT != 0) post { sendExtended(Clipboard.REQUEST or Clipboard.TEXT) }
            flags and Clipboard.REQUEST != 0 -> post { offered?.let { sendExtended(Clipboard.PROVIDE or Clipboard.TEXT, Clipboard.pack(it)) } }
            flags and Clipboard.PEEK != 0 -> post { sendExtended(Clipboard.NOTIFY or if (offered != null) Clipboard.TEXT else 0) }
        }
    }

    private fun update() {
        inp.skip(1)
        var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = 0; var y1 = 0
        var resized = false
        repeat(inp.u16()) {
            val x = inp.u16(); val y = inp.u16(); val w = inp.u16(); val h = inp.u16()
            val enc = inp.i32()
            when (enc) {
                Encoding.DESKTOP_SIZE -> { if (resize(w, h)) { resized = true; x0 = Int.MAX_VALUE; y0 = x0; x1 = 0; y1 = 0 } }
                Encoding.EXT_DESKTOP_SIZE -> {
                    val screens = inp.u8()
                    inp.skip(3L + screens * 16)
                    if (!(x == 1 && y != 0) && resize(w, h)) { resized = true; x0 = Int.MAX_VALUE; y0 = x0; x1 = 0; y1 = 0 }
                }
                Encoding.CURSOR -> cursor(x, y, w, h)
                Encoding.POINTER_POS -> listener.onPointerPos(x, y)
                else -> {
                    if (!fb.contains(x, y, w, h)) throw RfbException("Serveren sendte et bilde utenfor skjermen")
                    picture(enc, x, y, w, h)
                    if (w > 0 && h > 0) {
                        x0 = minOf(x0, x); y0 = minOf(y0, y); x1 = maxOf(x1, x + w); y1 = maxOf(y1, y + h)
                    }
                }
            }
        }
        if (x1 > x0 && y1 > y0) listener.onDamage(fb, x0, y0, x1 - x0, y1 - y0)
        post { requestOut = false; request(full = resized) }
    }

    private fun picture(enc: Int, x: Int, y: Int, w: Int, h: Int) = when (enc) {
        Encoding.RAW -> raw.decode(inp, fb, x, y, w, h)
        Encoding.COPY_RECT -> {
            val sx = inp.u16(); val sy = inp.u16()
            if (!fb.contains(sx, sy, w, h)) throw RfbException("Serveren sendte et bilde utenfor skjermen")
            synchronized(fb) { fb.copy(sx, sy, x, y, w, h) }
        }
        Encoding.HEXTILE -> hextile.decode(inp, fb, x, y, w, h)
        Encoding.ZRLE -> zrle.decode(inp, fb, x, y, w, h)
        Encoding.TIGHT -> tight.decode(inp, fb, x, y, w, h)
        else -> throw RfbException("Serveren brukte en bildekoding vi ikke ba om ($enc)")
    }

    private fun cursor(hotX: Int, hotY: Int, w: Int, h: Int) {
        if (w > 1024 || h > 1024) throw RfbException("Ugyldig musepeker fra serveren")
        if (w == 0 || h == 0) { listener.onCursor(null); return }
        val px = inp.bytes(w * h * 4)
        val stride = (w + 7) / 8
        val mask = inp.bytes(stride * h)
        val argb = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if ((mask[y * stride + x / 8].toInt() shr (7 - x % 8)) and 1 == 0) 0
            else Framebuffer.OPAQUE or (px[i * 4].toInt() and 0xFF) or
                ((px[i * 4 + 1].toInt() and 0xFF) shl 8) or ((px[i * 4 + 2].toInt() and 0xFF) shl 16)
        }
        listener.onCursor(CursorImage(w, h, hotX, hotY, argb))
    }

    private fun resize(w: Int, h: Int): Boolean {
        if (::fb.isInitialized && fb.width == w && fb.height == h) return false
        fb = Framebuffer.create(w, h)
        listener.onFramebuffer(fb)
        return true
    }

    // ---- Sending (alt på skrivetråden) ----

    private fun now() = System.nanoTime() / 1_000_000

    private fun guard(block: () -> Unit) {
        try { block() } catch (e: IOException) { closeSocket() }
    }

    private fun post(delayMs: Long = 0, block: () -> Unit) {
        try { writer.schedule({ guard(block) }, delayMs, TimeUnit.MILLISECONDS) } catch (_: RejectedExecutionException) {}
    }

    private fun sendRequest(incremental: Boolean, w: Int, h: Int) =
        Msg().u8(3).u8(if (incremental) 1 else 0).u16(0).u16(0).u16(w).u16(h).sendTo(out)

    private fun request(full: Boolean) {
        if (!ready || paused || requestOut) return
        val wait = if (full) 0 else lastRequest + minIntervalMs - now()
        if (wait > 0) {
            if (!requestTimed) { requestTimed = true; post(wait) { requestTimed = false; request(false) } }
            return
        }
        val f = fb
        sendRequest(!full, f.width, f.height)
        requestOut = true
        lastRequest = now()
    }

    /** Stille skjerm gir ingen data, så vi ber om én piksel for å se at forbindelsen lever. */
    private fun watchdog() {
        if (!ready || paused) return
        val silent = now() - maxOf(inp.lastRx, watchSince)
        if (silent > config.silenceLimitMs) {
            failure = RfbException("${config.host} har sluttet å svare")
            closeSocket()
        } else if (silent > 8_000) {
            sendRequest(false, 1, 1)
            requestOut = true
        }
    }

    /** Stopper bildestrømmen uten å koble fra, f.eks. når appen ligger i bakgrunnen. */
    fun setPaused(p: Boolean) = post {
        if (paused != p) {
            paused = p
            watchSince = now()
            if (!p) request(false)
        }
    }

    /** Henter ny ramme straks når et bilde går fra rutenett til fullskjerm. */
    fun wake() = post { request(false) }

    private val moveLock = Any()
    private var queuedMove: IntArray? = null

    fun pointer(x: Int, y: Int, buttons: Int) {
        synchronized(moveLock) {
            // Bevegelser som ikke er sendt ennå slås sammen, så pekeren ikke henger etter på trege linjer
            val q = queuedMove
            if (q != null && q[2] == buttons) { q[0] = x; q[1] = y; return }
            val m = intArrayOf(x, y, buttons)
            queuedMove = m
            post {
                synchronized(moveLock) { if (queuedMove === m) queuedMove = null }
                if (ready) Msg().u8(5).u8(m[2]).u16(m[0].coerceIn(0, fb.width - 1)).u16(m[1].coerceIn(0, fb.height - 1)).sendTo(out)
            }
        }
    }

    @Volatile private var encodings = config.encodings
    val bytesReceived get() = if (::inp.isInitialized) inp.received else 0L

    private var sentEncodings: List<Int>? = null

    private fun sendEncodings() {
        val encodings = encodings
        sentEncodings = encodings
        val enc = encodings.filter { it != Encoding.TIGHT || config.jpeg != null } + Encoding.PSEUDO
        Msg().u8(2).u8(0).u16(enc.size).also { b -> enc.forEach { b.i32(it) } }.sendTo(out)
    }

    /** Bytter bildekvalitet uten å koble til på nytt. Hele skjermen hentes igjen i den nye kvaliteten. */
    fun changeEncodings(list: List<Int>) {
        encodings = list
        post {
            if (!ready) return@post
            sendEncodings()
            if (!paused) { sendRequest(false, fb.width, fb.height); requestOut = true }
        }
    }

    private fun sendExtended(flags: Int, data: ByteArray = ByteArray(0)) =
        Msg(data.size + 12).u8(6).u8(0).u16(0).i32(-(data.size + 4)).i32(flags).raw(data).sendTo(out)

    /** Legger tekst på maskinens utklippstavle. Tastetrykk som sendes etterpå, kommer fram etterpå. */
    fun sendClipboard(text: String) = post {
        if (!ready) return@post
        val known = serverClipboard and Clipboard.TEXT != 0
        // LibVNCServer (x11vnc) melder støtte for UTF-8 uten «notify», men kaster ofte teksten. Derfor går
        // den klassiske meldingen først; en server som virkelig støtter UTF-8, erstatter den med neste melding.
        // x11vnc gir bytene uendret videre til programmer som ber om UTF-8, så de må sendes som UTF-8.
        val trusted = known && serverClipboard and Clipboard.NOTIFY != 0
        if (!trusted) {
            val b = if (known || Clipboard.passesBytesThrough(serverName)) Clipboard.encodeUtf8(text) else Clipboard.encodeClassic(text)
            Msg(b.size + 8).u8(6).u8(0).u16(0).i32(b.size).raw(b).sendTo(out)
            if (!known || text.all { it.code <= 0xFF }) return@post
        }
        offered = text
        // Små tekster kan sendes direkte. Ellers sier vi fra, og serveren henter når noen limer inn
        if (!trusted || text.toByteArray().size * 2L < serverUnsolicited) sendExtended(Clipboard.PROVIDE or Clipboard.TEXT, Clipboard.pack(text))
        else sendExtended(Clipboard.NOTIFY or Clipboard.TEXT)
    }

    fun key(keysym: Int, down: Boolean) = post {
        if (ready) Msg().u8(4).u8(if (down) 1 else 0).u16(0).i32(keysym).sendTo(out)
    }

    fun tapKey(keysym: Int) { key(keysym, true); key(keysym, false) }
}
