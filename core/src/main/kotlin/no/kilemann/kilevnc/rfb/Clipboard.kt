package no.kilemann.kilevnc.rfb

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Tekst på utklippstavlen: klassisk RFB (Latin-1) og utvidelsen «Extended Clipboard» (UTF-8). */
internal object Clipboard {
    const val MAX_BYTES = 1024 * 1024
    const val TEXT = 1
    const val CAPS = 1 shl 24
    const val REQUEST = 1 shl 25
    const val PEEK = 1 shl 26
    const val NOTIFY = 1 shl 27
    const val PROVIDE = 1 shl 28

    /** Noen servere sender UTF-8 også i den klassiske meldingen, så det prøves først. */
    fun decodeClassic(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
    } catch (e: CharacterCodingException) {
        String(b, Charsets.ISO_8859_1)
    }.trimEnd('\u0000').replace("\r\n", "\n")

    /** Tegn utenfor Latin-1 blir til «?». */
    fun encodeClassic(s: String): ByteArray = s.replace("\r\n", "\n").toByteArray(Charsets.ISO_8859_1)

    fun encodeUtf8(s: String): ByteArray = s.replace("\r\n", "\n").toByteArray()

    /** x11vnc kaller seg «maskin:0». Den og wayvnc sender bytene uendret videre, uansett hva standarden sier. */
    fun passesBytesThrough(serverName: String) = isX11vnc(serverName) || serverName.equals("WayVNC", ignoreCase = true)

    fun isX11vnc(serverName: String) = Regex(".+:\\d+").matches(serverName)

    /** Lengde, tekst med CRLF og avsluttende null, alt pakket med zlib. */
    fun pack(s: String): ByteArray {
        val t = (s.replace("\r\n", "\n").replace("\n", "\r\n") + "\u0000").toByteArray()
        val d = Deflater()
        try {
            d.setInput(Msg(t.size + 4).i32(t.size).raw(t).toByteArray())
            // Ikke finish(): LibVNCServer (x11vnc) bryter forbindelsen når zlib-strømmen er avsluttet
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            do { val n = d.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH); out.write(buf, 0, n) } while (n == buf.size)
            return out.toByteArray()
        } finally { d.end() }
    }

    /** Null hvis innholdet er ødelagt eller pakker ut til mer enn [MAX_BYTES]. */
    fun unpack(b: ByteArray, off: Int): String? {
        val inf = Inflater()
        try {
            inf.setInput(b, off, b.size - off)
            fun take(n: Int): ByteArray? {
                val r = ByteArray(n)
                var o = 0
                while (o < n) { val k = inf.inflate(r, o, n - o); if (k == 0) return null; o += k }
                return r
            }
            val n = ByteBuffer.wrap(take(4) ?: return null).int
            if (n < 0 || n > MAX_BYTES) return null
            return String(take(n) ?: return null, Charsets.UTF_8).trimEnd('\u0000').replace("\r\n", "\n")
        } catch (e: DataFormatException) {
            return null
        } finally { inf.end() }
    }
}
