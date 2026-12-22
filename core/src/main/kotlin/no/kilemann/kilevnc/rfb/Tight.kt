package no.kilemann.kilevnc.rfb

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Pakker ut JPEG. Android og Java har hver sin, så plattformen må levere den. Null betyr ødelagt bilde. */
fun interface JpegDecoder {
    /** Returnerer [w] × [h] piksler som ARGB. */
    fun decode(data: ByteArray, length: Int, w: Int, h: Int): IntArray?
}

/** Hvor mye bildet kan forenkles for å spare data. */
enum class Quality(val encodings: List<Int>) {
    /** Uten tap: hver piksel er lik. */
    SHARP(Encoding.PICTURE),
    /** Foto og overganger som JPEG, tekst og flater uten tap. */
    BALANCED(listOf(Encoding.TIGHT) + Encoding.PICTURE + listOf(Encoding.jpegQuality(6), Encoding.compression(2))),
    /** Synlig grovere bilde, minst data. */
    LOW(listOf(Encoding.TIGHT) + Encoding.PICTURE + listOf(Encoding.jpegQuality(1), Encoding.compression(2))),
}

class TightDecoder(private val jpeg: JpegDecoder?) {
    private val streams = arrayOfNulls<Inflater>(4)
    private var packed = ByteArray(0)
    private var row = ByteArray(0)
    private var above = ByteArray(0)
    private val palette = IntArray(256)
    private val three = ByteArray(3)

    private fun bad(): Nothing = throw RfbException("Ugyldig Tight-data fra serveren")

    /** I motsetning til resten av RFB kommer fargene her som R, G, B. */
    private fun rgb(b: ByteArray, o: Int) =
        Framebuffer.OPAQUE or ((b[o].toInt() and 0xFF) shl 16) or ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o + 2].toInt() and 0xFF)

    private fun pixel(inp: RfbInput): Int { inp.read(three); return rgb(three, 0) }

    private fun compactLength(inp: RfbInput): Int {
        var b = inp.u8()
        var n = b and 0x7F
        if (b and 0x80 != 0) {
            b = inp.u8()
            n = n or ((b and 0x7F) shl 7)
            if (b and 0x80 != 0) n = n or (inp.u8() shl 14)
        }
        return n
    }

    private fun readPacked(inp: RfbInput, n: Int) {
        if (packed.size < n) packed = ByteArray(n)
        inp.read(packed, 0, n)
    }

    fun decode(inp: RfbInput, fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {
        val control = inp.u8()
        for (i in 0..3) if (control and (1 shl i) != 0) streams[i]?.reset()
        when (val type = control shr 4) {
            8 -> { val c = pixel(inp); synchronized(fb) { fb.fill(x, y, w, h, c) } }
            9 -> {
                val n = compactLength(inp)
                readPacked(inp, n)
                val px = jpeg?.decode(packed, n, w, h) ?: bad()
                if (px.size < w * h) bad()
                synchronized(fb) { for (r in 0 until h) System.arraycopy(px, r * w, fb.pixels, (y + r) * fb.width + x, w) }
            }
            in 0..7 -> basic(inp, fb, x, y, w, h, stream = type and 3, filter = if (type and 4 != 0) inp.u8() else 0)
            else -> bad()
        }
    }

    private fun basic(inp: RfbInput, fb: Framebuffer, x: Int, y: Int, w: Int, h: Int, stream: Int, filter: Int) {
        var colors = 0
        if (filter == 1) {
            colors = inp.u8() + 1
            for (i in 0 until colors) palette[i] = pixel(inp)
        } else if (filter != 0 && filter != 2) bad()
        val rowBytes = if (filter != 1) w * 3 else if (colors <= 2) (w + 7) / 8 else w
        if (rowBytes == 0 || h == 0) return
        if (row.size < rowBytes) row = ByteArray(rowBytes)
        if (filter == 2) { if (above.size < rowBytes) above = ByteArray(rowBytes); above.fill(0) }

        // Under 12 byte lønner det seg ikke å pakke, så da kommer dataene rått
        var packedLength = 0
        val inflater = if (rowBytes.toLong() * h < 12) null else {
            val n = compactLength(inp)
            readPacked(inp, n)
            packedLength = n
            (streams[stream] ?: Inflater().also { streams[stream] = it }).also { it.setInput(packed, 0, n) }
        }
        for (r in 0 until h) {
            if (inflater == null) inp.read(row, 0, rowBytes) else inflate(inflater, rowBytes, if (r == 0) packedLength else 0)
            if (filter == 2) gradient(w)
            synchronized(fb) {
                val o = (y + r) * fb.width + x
                when {
                    filter != 1 -> for (c in 0 until w) fb.pixels[o + c] = rgb(row, c * 3)
                    colors <= 2 -> for (c in 0 until w) {
                        val k = (row[c shr 3].toInt() shr (7 - (c and 7))) and 1
                        fb.pixels[o + c] = palette[if (k < colors) k else bad()]
                    }
                    else -> for (c in 0 until w) {
                        val k = row[c].toInt() and 0xFF
                        fb.pixels[o + c] = palette[if (k < colors) k else bad()]
                    }
                }
            }
        }
        // Synk-markøren til slutt må leses ut før neste rektangel
        if (inflater != null) try { if (inflater.inflate(three) != 0) bad() } catch (e: DataFormatException) { bad() }
    }

    /** [restart] er lengden på dataene når de kan være starten på en ny strøm, ellers 0. */
    private fun inflate(inf: Inflater, n: Int, restart: Int) {
        var o = 0
        while (o < n) {
            val k = try { inf.inflate(row, o, n - o) } catch (e: DataFormatException) {
                if (o > 0 || !startsZlib(packed, restart)) bad()
                inf.reset()
                inf.setInput(packed, 0, restart)
                try { inf.inflate(row, 0, n) } catch (e: DataFormatException) { bad() }
            }
            if (k == 0) bad()
            o += k
        }
    }

    /** Hver farge er lagret som avvik fra venstre + over - skrått over. */
    private fun gradient(w: Int) {
        for (i in 0 until w * 3) {
            val up = above[i].toInt() and 0xFF
            val left = if (i >= 3) row[i - 3].toInt() and 0xFF else 0
            val corner = if (i >= 3) above[i - 3].toInt() and 0xFF else 0
            row[i] = (row[i] + (left + up - corner).coerceIn(0, 255)).toByte()
        }
        System.arraycopy(row, 0, above, 0, w * 3)
    }

    fun close() = streams.forEach { it?.end() }
}
