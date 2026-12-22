package no.kilemann.kilevnc.rfb

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream

/** Feil som skal vises til brukeren. [retry] = false betyr at automatisk ny tilkobling ikke hjelper. */
class RfbException(
    message: String, val retry: Boolean = true, cause: Throwable? = null, val kind: Kind = Kind.OTHER,
) : Exception(message, cause) {
    enum class Kind { REFUSED, NO_ANSWER, UNKNOWN_HOST, NOT_VNC, AUTH, KEY_CHANGED, OTHER }
}

/** Bufret leser med big-endian-tall, slik RFB bruker. */
class RfbInput(@Volatile private var src: InputStream) {
    private val buf = ByteArray(64 * 1024)
    private var pos = 0
    private var end = 0

    /** Antall byte mottatt, etter eventuell dekryptering. */
    @Volatile var received = 0L
        private set

    /** Når det sist kom data (ms). Leses av vakthunden. */
    @Volatile var lastRx = System.nanoTime() / 1_000_000
        private set

    /**
     * Bytter kilde, f.eks. til kryptert strøm. Serveren kan ha sendt neste melding allerede,
     * så bytes som ligger i bufferet, går tilbake til den gamle kilden først.
     */
    fun switchTo(wrap: (InputStream) -> InputStream) {
        val rest = buf.copyOfRange(pos, end)
        pos = end
        src = wrap(if (rest.isEmpty()) src else SequenceInputStream(ByteArrayInputStream(rest), src))
    }

    private fun fill() {
        val n = src.read(buf, 0, buf.size)
        if (n <= 0) throw EOFException("Serveren lukket forbindelsen")
        pos = 0
        end = n
        lastRx = System.nanoTime() / 1_000_000
        received += n
    }

    fun u8(): Int {
        if (pos == end) fill()
        return buf[pos++].toInt() and 0xFF
    }

    fun u16(): Int = (u8() shl 8) or u8()
    fun i32(): Int = (u16() shl 16) or u16()

    fun read(dst: ByteArray, off: Int = 0, len: Int = dst.size) {
        var o = off
        var left = len
        while (left > 0) {
            if (pos == end) fill()
            val n = minOf(left, end - pos)
            System.arraycopy(buf, pos, dst, o, n)
            pos += n; o += n; left -= n
        }
    }

    fun bytes(n: Int) = ByteArray(n).also { read(it) }

    fun skip(n: Long) {
        var left = n
        while (left > 0) {
            if (pos == end) fill()
            val k = minOf(left, (end - pos).toLong()).toInt()
            pos += k; left -= k
        }
    }

    /** Lengdefelt fra serveren er ikke til å stole på, så de kontrolleres alltid mot en øvre grense. */
    fun length(max: Int, what: String): Int {
        val n = i32()
        if (n < 0 || n > max) throw RfbException("Ugyldig lengde på $what fra serveren ($n)")
        return n
    }

    fun text(max: Int, what: String) = String(bytes(length(max, what)), Charsets.UTF_8)
}

/** Bygger én RFB-melding. */
class Msg(capacity: Int = 32) {
    private var b = ByteArray(capacity)
    private var n = 0
    private fun room(k: Int) { if (n + k > b.size) b = b.copyOf(maxOf(b.size * 2, n + k)) }
    fun u8(v: Int): Msg { room(1); b[n++] = v.toByte(); return this }
    fun u16(v: Int): Msg = u8(v ushr 8).u8(v)
    fun i32(v: Int): Msg = u16(v ushr 16).u16(v)
    fun raw(a: ByteArray): Msg { room(a.size); System.arraycopy(a, 0, b, n, a.size); n += a.size; return this }
    fun toByteArray(): ByteArray = b.copyOf(n)
    fun sendTo(o: OutputStream) { o.write(toByteArray()); o.flush() }
}
