import no.kilemann.kilevnc.rfb.*
import java.io.*
import java.util.concurrent.*

/** Tester RFB-kjernen mot ekte servere. Se run.sh. */
class Probe(cfg: RfbConfig) : RfbListener {
    val up = CountDownLatch(1); val closed = CountDownLatch(1)
    @Volatile var fb: Framebuffer? = null; @Volatile var error: RfbException? = null
    @Volatile var sec = 0; @Volatile var name = ""; @Volatile var cursors = 0; @Volatile var updates = 0
    val client = RfbClient(cfg, this)
    override fun onConnected(name: String, securityType: Int) { sec = securityType; this.name = name }
    override fun onFramebuffer(fb: Framebuffer) { this.fb = fb }
    override fun onDamage(fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) { updates++; up.countDown() }
    override fun onCursor(cursor: CursorImage?) { cursors++ }
    override fun onClosed(error: RfbException?) { this.error = error; up.countDown(); closed.countDown() }
}
var fails = 0
fun check(what: String, ok: Boolean, extra: String = "") { println((if (ok) "OK    " else "FEIL  ") + what + " " + extra); if (!ok) fails++ }

fun sh(display: String, cmd: String): ByteArray {
    val p = ProcessBuilder("bash", "-c", cmd).apply { environment()["DISPLAY"] = display; redirectError(ProcessBuilder.Redirect.DISCARD) }.start()
    val b = p.inputStream.readBytes(); p.waitFor(); return b
}
/** Fasit: skjermbilde tatt av X-serveren selv. */
fun truth(display: String): Pair<IntArray, IntArray> {
    val d = sh(display, "xwd -root -silent")
    fun u(i: Int) = ((d[i*4].toInt() and 255) shl 24) or ((d[i*4+1].toInt() and 255) shl 16) or ((d[i*4+2].toInt() and 255) shl 8) or (d[i*4+3].toInt() and 255)
    val w = u(4); val h = u(5); val bpl = u(12); val o = u(0) + u(19) * 12
    return intArrayOf(w, h) to IntArray(w * h) { i -> val q = o + (i / w) * bpl + (i % w) * 4
        (255 shl 24) or ((d[q+2].toInt() and 255) shl 16) or ((d[q+1].toInt() and 255) shl 8) or (d[q].toInt() and 255) }
}
fun diff(p: Probe, display: String): String {
    var last = ""
    repeat(12) {
        val (wh, t) = truth(display); val f = p.fb!!
        last = if (f.width != wh[0] || f.height != wh[1]) "størrelse ${f.width}x${f.height} mot ${wh[0]}x${wh[1]}"
        else synchronized(f) { var n = 0; for (i in t.indices) if (t[i] != f.pixels[i]) n++; if (n == 0) "" else {
            val bad = t.indices.filter { t[it] != f.pixels[it] }; val loc = String(sh(display, "xdotool getmouselocation")).trim()
            "$n avvikende piksler i x ${bad.minOf { it % f.width }}-${bad.maxOf { it % f.width }}, y ${bad.first() / f.width}-${bad.last() / f.width}; peker $loc" } }
        if (last == "") return ""
        Thread.sleep(400)
    }
    return last
}

fun main(a: Array<String>) {
    val mode = a[0]; val port = a[1].toInt(); val display = a[2]
    when (mode) {
        "picture" -> for ((n, e) in listOf("ZRLE" to 16, "Hextile" to 5, "Raw" to 0)) {
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig", encodings = listOf(e, Encoding.COPY_RECT)))
            p.client.start(); p.up.await(10, TimeUnit.SECONDS)
            // TigerVNC tegner pekeren inn i bildet til vi har den på samme sted som serveren; xwd tar den ikke med
            p.client.pointer(400, 300, 0); Thread.sleep(300); p.client.pointer(512, 384, 0); Thread.sleep(1500)
            check("$n første bilde", p.error == null && diff(p, display) == "", p.error?.message ?: diff(p, display))
            // Skap bevegelse: rulling, flytting av vindu og mye nytt innhold
            sh(display, "xterm -fa Mono -geometry 90x24+30+40 -e 'for i in \$(seq 1 400); do echo \"\$i \$(head -c 40 /dev/urandom | base64)\"; done; sleep 4' & sleep 1.5; W=\$(xdotool search --class xterm | tail -1); for x in 50 90 130 200 160 60; do xdotool windowmove \$W \$x \$((x+20)); sleep .1; done")
            val r = diff(p, display)
            check("$n etter bevegelse", r == "" && p.error == null, "$r (${p.updates} oppdateringer, ${p.cursors} pekere) ${p.error?.message ?: ""}")
            p.client.close(); p.closed.await(5, TimeUnit.SECONDS); check("$n kobler fra rent", p.closed.count == 0L && p.error == null)
            Thread.sleep(3000)
        }
        "auth" -> {
            for (t in a[3].split(",").map { it.toInt() }) {
                val keys = mutableListOf<String>()
                val p = Probe(RfbConfig("127.0.0.1", port, a[4], "hemmelig", { keys += it; true }, securityTypes = listOf(t)))
                p.client.start(); p.up.await(15, TimeUnit.SECONDS)
                check("innlogging ${SecurityType.name(t)} ($t)", p.error == null && p.sec == t && diff(p, display) == "", p.error?.message ?: keys.toString()); p.client.close()
                val q = Probe(RfbConfig("127.0.0.1", port, a[4], "feil", securityTypes = listOf(t)))
                q.client.start(); q.closed.await(20, TimeUnit.SECONDS)
                check("feil passord avvises ($t)", q.error?.retry == false, q.error?.message ?: "ingen feil")
            }
        }
        "input" -> {
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig")); p.client.start(); p.up.await(10, TimeUnit.SECONDS)
            repeat(200) { p.client.pointer(it, it, 0) }; p.client.pointer(321, 234, 0); Thread.sleep(500)
            val loc = String(sh(display, "xdotool getmouselocation")); check("musepeker", "x:321 y:234" in loc, loc.trim())
            File("/tmp/typed.txt").delete()
            val x = Thread { sh(display, "timeout 8 xterm -u8 -geometry 80x24+0+0 -e 'cat > /tmp/typed.txt'") }; x.start(); Thread.sleep(2000)
            p.client.pointer(100, 100, 0); p.client.pointer(100, 100, 1); p.client.pointer(100, 100, 0); Thread.sleep(300)
            "Hei æøåÆØÅ @{}[]\\|€ 123".codePoints().forEach { p.client.tapKey(Keysym.ofChar(it)); Thread.sleep(40) }
            p.client.tapKey(Keysym.ENTER); Thread.sleep(500)
            val s = File("/tmp/typed.txt").readText(); check("tastatur", s == "Hei æøåÆØÅ @{}[]\\|€ 123\n", s.trim())
            x.join()
            if (a[3] == "resize") { sh(display, "xrandr -s 800x600"); Thread.sleep(800); check("endret skjermstørrelse", p.fb!!.width == 800 && diff(p, display) == "", "${p.fb!!.width}x${p.fb!!.height} ${diff(p, display)}"); sh(display, "xrandr -s 1024x768") }
            // Pause skal stoppe strømmen, og fortsett skal hente alt som skjedde imens
            p.client.setPaused(true); Thread.sleep(300); sh(display, "xsetroot -solid '#225577'"); Thread.sleep(700); val u = p.updates
            sh(display, "xsetroot -solid '#775522'"); Thread.sleep(700); check("pause", p.updates == u, "${p.updates - u} oppdateringer i pause")
            p.client.setPaused(false); check("fortsett", diff(p, display) == "", diff(p, display)); p.client.close()
        }
        "freeze" -> {
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig", silenceLimitMs = 15_000)); p.client.start(); p.up.await(10, TimeUnit.SECONDS)
            Thread.sleep(25_000); check("stille skjerm holdes tilkoblet", p.error == null && p.closed.count == 1L)
            val pid = a[3]; sh(display, "kill -STOP $pid"); p.closed.await(45, TimeUnit.SECONDS); sh(display, "kill -CONT $pid")
            check("vakthund oppdager hengt server", p.error != null, p.error?.message ?: "")
        }
        "down" -> { val p = Probe(RfbConfig("127.0.0.1", port)); p.client.start(); p.closed.await(10, TimeUnit.SECONDS); check("server nede", p.error?.retry == true, p.error?.message ?: "") }
    }
    if (fails > 0) System.exit(1)
    System.exit(0)
}
