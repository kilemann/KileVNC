package no.kilemann.kilevnc.rfb

import java.util.zip.DataFormatException
import java.util.zip.Inflater

object Encoding {
    const val RAW = 0
    const val COPY_RECT = 1
    const val HEXTILE = 5
    const val TIGHT = 7
    const val ZRLE = 16
    const val DESKTOP_SIZE = -223
    const val POINTER_POS = -232
    const val CURSOR = -239
    const val EXT_DESKTOP_SIZE = -308
    const val EXT_CLIPBOARD = 0xC0A1E5CE.toInt()

    /** 0 er grovest og 9 er best. Uten denne sender ikke serveren JPEG. */
    fun jpegQuality(level: Int) = -32 + level
    fun compression(level: Int) = -256 + level

    /** Foretrukket rekkefølge, best først. */
    val PICTURE = listOf(ZRLE, HEXTILE, COPY_RECT, RAW)
    val PSEUDO = listOf(CURSOR, POINTER_POS, EXT_DESKTOP_SIZE, DESKTOP_SIZE, EXT_CLIPBOARD)
}

/** Vi ber alltid om 32 bit little-endian, så hver piksel kommer som B, G, R, (ubrukt). */
private fun bgr(b: ByteArray, o: Int) =
    Framebuffer.OPAQUE or (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16)

class RawDecoder {
    private var row = ByteArray(0)
    fun decode(inp: RfbInput, fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {
        if (row.size < w * 4) row = ByteArray(w * 4)
        for (r in y until y + h) {
            inp.read(row, 0, w * 4)
            synchronized(fb) {
                var d = r * fb.width + x
                var s = 0
                repeat(w) { fb.pixels[d++] = bgr(row, s); s += 4 }
            }
        }
    }
}

class HextileDecoder {
    private val px = ByteArray(16 * 16 * 4)
    private fun pixel(inp: RfbInput): Int { inp.read(px, 0, 4); return bgr(px, 0) }

    fun decode(inp: RfbInput, fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {
        var bg = Framebuffer.OPAQUE
        var fg = Framebuffer.OPAQUE
        for (ty in y until y + h step 16) for (tx in x until x + w step 16) {
            val tw = minOf(16, x + w - tx)
            val th = minOf(16, y + h - ty)
            val flags = inp.u8()
            if (flags and 1 != 0) {
                inp.read(px, 0, tw * th * 4)
                synchronized(fb) {
                    var s = 0
                    for (r in 0 until th) for (c in 0 until tw) {
                        fb.pixels[(ty + r) * fb.width + tx + c] = bgr(px, s); s += 4
                    }
                }
                continue
            }
            if (flags and 2 != 0) bg = pixel(inp)
            if (flags and 4 != 0) fg = pixel(inp)
            synchronized(fb) { fb.fill(tx, ty, tw, th, bg) }
            if (flags and 8 != 0) repeat(inp.u8()) {
                val color = if (flags and 16 != 0) pixel(inp) else fg
                val xy = inp.u8()
                val wh = inp.u8()
                val sx = xy shr 4; val sy = xy and 15
                val sw = (wh shr 4) + 1; val sh = (wh and 15) + 1
                if (sx + sw > tw || sy + sh > th) throw RfbException("Ugyldig Hextile-data fra serveren")
                synchronized(fb) { fb.fill(tx + sx, ty + sy, sw, sh, color) }
            }
        }
    }
}

/**
 * Starter disse dataene en ny zlib-strøm? RFB krever én strøm gjennom hele økten, men wayvnc begynner på nytt når
 * kodingen byttes. En fortsettelse med samme første byte (0x78) ville vært en rå blokk med feil kontrollfelt, så
 * den gamle strømmen feiler alltid med en gang og kan trygt byttes ut.
 */
internal fun startsZlib(b: ByteArray, len: Int) =
    len >= 2 && (b[0].toInt() and 0x0F) == 8 && (((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)) % 31 == 0

class ZrleDecoder {
    private val inflater = Inflater() // Samme zlib-strøm gjennom hele økten
    private var packed = ByteArray(0)
    private val out = ByteArray(32 * 1024)
    private var pos = 0
    private var end = 0
    private val tile = IntArray(64 * 64)
    private val palette = IntArray(128)
    private val three = ByteArray(3)

    private fun bad(): Nothing = throw RfbException("Ugyldig ZRLE-data fra serveren")

    private fun u8(): Int {
        if (pos == end) {
            end = try { inflater.inflate(out) } catch (e: DataFormatException) { bad() }
            pos = 0
            if (end == 0) bad()
        }
        return out[pos++].toInt() and 0xFF
    }

    private fun cpixel(): Int {
        if (end - pos >= 3) { val c = bgr(out, pos); pos += 3; return c }
        for (i in 0..2) three[i] = u8().toByte()
        return bgr(three, 0)
    }

    private fun runLength(): Int {
        var n = 1
        while (true) { val b = u8(); n += b; if (n > 4096) bad(); if (b != 255) return n }
    }

    fun decode(inp: RfbInput, fb: Framebuffer, x: Int, y: Int, w: Int, h: Int) {
        val len = inp.length(256 * 1024 * 1024, "ZRLE-data")
        // Leses i biter, så et falskt lengdefelt ikke kan reservere masse minne
        var got = 0
        while (got < len) {
            val n = minOf(len - got, 1 shl 20)
            if (packed.size < got + n) packed = packed.copyOf(minOf(len.toLong(), maxOf(packed.size * 2L, (got + n).toLong())).toInt())
            inp.read(packed, got, n)
            got += n
        }
        inflater.setInput(packed, 0, len)
        if (len > 0) {
            end = try { inflater.inflate(out) } catch (e: DataFormatException) {
                if (!startsZlib(packed, len)) bad()
                inflater.reset()
                inflater.setInput(packed, 0, len)
                try { inflater.inflate(out) } catch (e: DataFormatException) { bad() }
            }
            pos = 0
        }
        for (ty in y until y + h step 64) for (tx in x until x + w step 64) {
            val tw = minOf(64, x + w - tx)
            val th = minOf(64, y + h - ty)
            val n = tw * th
            val sub = u8()
            when {
                sub == 0 -> for (i in 0 until n) tile[i] = cpixel()
                sub == 1 -> java.util.Arrays.fill(tile, 0, n, cpixel())
                sub in 2..16 -> {
                    for (i in 0 until sub) palette[i] = cpixel()
                    val bits = if (sub == 2) 1 else if (sub <= 4) 2 else 4
                    var i = 0
                    repeat(th) {
                        var left = 0
                        var b = 0
                        repeat(tw) {
                            if (left == 0) { b = u8(); left = 8 }
                            left -= bits
                            val k = (b shr left) and ((1 shl bits) - 1)
                            if (k >= sub) bad()
                            tile[i++] = palette[k]
                        }
                    }
                }
                sub == 128 -> {
                    var i = 0
                    while (i < n) {
                        val c = cpixel()
                        val r = runLength()
                        if (i + r > n) bad()
                        java.util.Arrays.fill(tile, i, i + r, c)
                        i += r
                    }
                }
                sub >= 130 -> {
                    val size = sub - 128
                    for (i in 0 until size) palette[i] = cpixel()
                    var i = 0
                    while (i < n) {
                        val k = u8()
                        val r = if (k and 128 != 0) runLength() else 1
                        if ((k and 127) >= size || i + r > n) bad()
                        java.util.Arrays.fill(tile, i, i + r, palette[k and 127])
                        i += r
                    }
                }
                else -> bad()
            }
            synchronized(fb) {
                for (r in 0 until th) System.arraycopy(tile, r * tw, fb.pixels, (ty + r) * fb.width + tx, tw)
            }
        }
        // zlib kan ha en avsluttende synk-markør igjen; den må leses ut før neste rektangel
        if (pos != end) bad()
        try { if (inflater.inflate(out) != 0) bad() } catch (e: DataFormatException) { bad() }
        pos = 0; end = 0
    }

    fun close() = inflater.end()
}
