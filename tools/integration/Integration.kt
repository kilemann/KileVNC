import no.kilemann.kilevnc.rfb.*
import no.kilemann.kilevnc.rfb.Probe as StatusProbe
import java.io.*
import java.util.concurrent.*

/** Tester RFB-kjernen mot ekte servere. Se run.sh. */
class Probe(cfg: RfbConfig) : RfbListener {
    val up = CountDownLatch(1); val closed = CountDownLatch(1)
    @Volatile var fb: Framebuffer? = null; @Volatile var error: RfbException? = null
    val clips = java.util.Collections.synchronizedList(mutableListOf<String>())
    override fun onClipboard(text: String) { clips += text }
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
        "clip" -> {
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig")); p.client.start(); p.up.await(10, TimeUnit.SECONDS); Thread.sleep(a[4].toLong() * 1000) // x11vnc venter 15 s etter tilkobling, og 45 s uten skrivebord
            fun copy(s: String) { File("/tmp/clip.txt").writeText(s); sh(display, "xclip -selection clipboard -i /tmp/clip.txt >/dev/null 2>&1"); repeat(60) { if (p.clips.lastOrNull() != s) Thread.sleep(200) } }
            fun paste() = String(sh(display, "timeout 5 xclip -selection clipboard -o -t ${a[3]}"), if (a[3] == "STRING") Charsets.ISO_8859_1 else Charsets.UTF_8)
            println("      server tar imot UTF-8: ${p.client.clipboardUtf8}")
            copy("Blåbær på øya\nlinje 2"); check("fra maskinen, æøå", p.clips.lastOrNull() == "Blåbær på øya\nlinje 2", p.clips.toString())
            p.client.sendClipboard("Ærlig talt, Åse"); Thread.sleep(1000); paste().let { check("til maskinen, æøå", it == "Ærlig talt, Åse", it) }
            val euro = "100 € 😀"; val long = "linje æ\n".repeat(20_000)
            copy(euro); val got = p.clips.lastOrNull(); println("      fra maskinen, € og emoji: $got")
            p.client.sendClipboard(euro); Thread.sleep(1000); val back = paste(); println("      til maskinen, € og emoji: $back")
            if (p.client.clipboardUtf8) check("alle tegn begge veier", got == euro && back == euro)
            p.client.sendClipboard(long); Thread.sleep(1500); paste().let { check("lang tekst", it == long, "${it.length} av ${long.length} tegn") }
            check("tilkoblingen lever", p.error == null && p.closed.count == 1L, p.error?.message ?: ""); p.client.close()
        }
        "probe" -> {
            fun pr(port: Int, pw: String = "hemmelig", host: String = "127.0.0.1", t: Int = 3000, user: String = "") = StatusProbe.check(RfbConfig(host, port, user, pw, connectTimeoutMs = t))
            pr(port).let { check("klar", it is ProbeResult.Ready, it.toString()) }
            pr(5972).let { check("klar med RSA-AES", it is ProbeResult.Ready, it.toString()) }
            pr(5973).let { check("klar mot x11vnc", it is ProbeResult.Ready, it.toString()) }
            check("ingen server", pr(5998) == ProbeResult.Refused)
            check("ukjent navn", pr(5900, host = "finnes-ikke.invalid") == ProbeResult.UnknownHost)
            // Noen sandkasser avviser all trafikk ut med en gang. Da finnes ingen adresse som bare ikke svarer
            val firewalled = try { java.net.Socket().use { it.connect(java.net.InetSocketAddress("203.0.113.5", 5900), 800) }; false } catch (e: java.net.ConnectException) { true } catch (e: Exception) { false }
            if (firewalled) println("      svarer ikke: hoppet over, nettverket her avviser alt")
            else pr(5900, host = "10.255.255.1", t = 800).let { check("svarer ikke", it == ProbeResult.NoAnswer, it.toString()) }
            val silent = java.net.ServerSocket(5997); Thread { while (true) try { silent.accept() } catch (e: Exception) { break } }.start()
            pr(5997, t = 800).let { check("ikke VNC", it == ProbeResult.NotVnc, it.toString()) }; silent.close()
            pr(port, "feil").let { check("feil passord", it == ProbeResult.WrongPassword, it.toString()) }
            // Mange sjekker mot TigerVNC med standard utestenging skal ikke stenge oss ute
            val n = (1..40).count { pr(port) is ProbeResult.Ready }
            check("40 sjekker på rad", n == 40, "$n av 40")
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig")); p.client.start(); p.up.await(10, TimeUnit.SECONDS)
            check("innlogging virker etter mange sjekker", p.error == null && p.fb != null, p.error?.message ?: ""); p.client.close()
        }
        "quality" -> {
            val jpeg = JpegDecoder { d, n, w, h -> javax.imageio.ImageIO.read(ByteArrayInputStream(d, 0, n))?.takeIf { it.width == w && it.height == h }?.getRGB(0, 0, w, h, null, 0, w) }
            val wayland = display.startsWith("wayland")
            fun want(): Pair<IntArray, IntArray> {
                if (!wayland) return truth(display)
                sh("", "grim /tmp/grim.png"); val i = javax.imageio.ImageIO.read(File("/tmp/grim.png"))
                return intArrayOf(i.width, i.height) to IntArray(i.width * i.height) { k -> i.getRGB(k % i.width, k / i.width) or (255 shl 24) }
            }
            /** Gjennomsnittlig avvik per fargekanal, 0-255. */
            fun error(p: Probe): Double {
                val (wh, t) = want(); val f = p.fb!!; if (f.width != wh[0] || f.height != wh[1]) return 999.0
                return synchronized(f) { var e = 0L; for (i in t.indices) for (s in 0..16 step 8) e += Math.abs((t[i] shr s and 255) - (f.pixels[i] shr s and 255)); e.toDouble() / t.size / 3 }
            }
            val p = Probe(RfbConfig("127.0.0.1", port, a[3], "hemmelig", jpeg = jpeg)); p.client.start(); p.up.await(15, TimeUnit.SECONDS); p.client.pointer(5, 5, 0); Thread.sleep(1500)
            val size = HashMap<Quality, Long>()
            for (q in listOf(Quality.SHARP, Quality.BALANCED, Quality.LOW, Quality.SHARP, Quality.LOW, Quality.BALANCED)) {
                val before = p.client.bytesReceived; p.client.changeEncodings(q.encodings); Thread.sleep(2500)
                val kb = (p.client.bytesReceived - before) / 1024; size.putIfAbsent(q, kb); val e = error(p)
                check("$q", p.error == null && p.closed.count == 1L && e < (if (q == Quality.SHARP) 0.05 else if (q == Quality.BALANCED) 5.5 else 9.0), "avvik %.2f, $kb kB ${p.error?.message ?: ""}".format(e))
            }
            // TigerVNC sender hele bildet på nytt uten tap når skjermen står stille, så der sier summen ingenting
            if (a[4] == "size") check("lavere kvalitet gir mindre data", size[Quality.LOW]!! < size[Quality.BALANCED]!! && size[Quality.BALANCED]!! < size[Quality.SHARP]!!, size.toString())
            p.client.close()
        }
        "freeze" -> {
            val p = Probe(RfbConfig("127.0.0.1", port, password = "hemmelig", silenceLimitMs = 15_000)); p.client.start(); p.up.await(10, TimeUnit.SECONDS)
            Thread.sleep(25_000); check("stille skjerm holdes tilkoblet", p.error == null && p.closed.count == 1L)
            val pid = a[3]; sh(display, "kill -STOP $pid"); p.closed.await(45, TimeUnit.SECONDS); sh(display, "kill -CONT $pid")
            check("vakthund oppdager hengt server", p.error != null, p.error?.message ?: "status på prosess $pid: ${File("/proc/$pid/stat").takeIf { it.exists() }?.readText()?.take(40)}, lukket ${p.closed.count == 0L}")
        }
        "down" -> { val p = Probe(RfbConfig("127.0.0.1", port)); p.client.start(); p.closed.await(10, TimeUnit.SECONDS); check("server nede", p.error?.retry == true, p.error?.message ?: "") }
    }
    if (fails > 0) System.exit(1)
    System.exit(0)
}
