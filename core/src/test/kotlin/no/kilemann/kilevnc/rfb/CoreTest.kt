package no.kilemann.kilevnc.rfb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class CoreTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun eaxFølgerPubliserteTestvektorer() {
        assertArrayEquals(
            hex("E037830E8389F27B025A2D6527E79D01"),
            AesEax(hex("233952DEE4D5ED5F9B9C6D6FF80FF478")).seal(hex("6BFB914FD07EAE6B"), ByteArray(0), hex("62EC67F9C3A4A407FCB2A8C49031A8B3")))
        assertArrayEquals(
            hex("19DD5C4C9331049D0BDAB0277408F67967E5"),
            AesEax(hex("91945D3F4DCBEE0BF45EF52255F095A4")).seal(hex("FA3BFD4806EB53FA"), hex("F7FB"), hex("BECAF043B0A23D843194BA972C66DEBD")))
    }

    @Test fun endretKryptertMeldingAvvises() {
        val key = ByteArray(16) { it.toByte() }
        val head = byteArrayOf(0, 5)
        val sealed = AesEax(key).seal(head, "hallo".toByteArray())
        assertEquals("hallo", String(AesEax(key).open(head, sealed)))
        sealed[2] = (sealed[2] + 1).toByte()
        assertThrows(RfbException::class.java) { AesEax(key).open(head, sealed) }
    }

    @Test fun bytteAvStrømTarVarePåBufretData() {
        val inp = RfbInput(ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        assertEquals(1, inp.u8())
        inp.switchTo { src -> object : InputStream() {
            override fun read() = src.read().let { if (it < 0) it else it * 10 }
        } }
        assertEquals(20, inp.u8())
        assertEquals(30, inp.u8())
    }

    @Test fun keysymForNorskeTegnOgEuro() {
        assertEquals(0xE5, Keysym.ofChar('å'.code))
        assertEquals(0x010020AC, Keysym.ofChar('€'.code))
        assertEquals(Keysym.ENTER, Keysym.ofChar('\n'.code))
        assertEquals(0xFFC9, Keysym.f(12))
    }

    @Test fun utklippstavleTålerAlleTegnOgLinjeskift() {
        val s = "æøå € 😀\nlinje 2"
        assertEquals(s, Clipboard.unpack(Clipboard.pack(s), 0))
        assertEquals("æøå", Clipboard.decodeClassic("æøå".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("æøå €", Clipboard.decodeClassic("æøå €".toByteArray()))
        assertEquals("a\nb ?", String(Clipboard.encodeClassic("a\r\nb €"), Charsets.ISO_8859_1))
    }

    @Test fun gjenkjennerServereSomVilHaUtf8() {
        assertEquals(true, Clipboard.passesBytesThrough("minipc:0"))
        assertEquals(true, Clipboard.passesBytesThrough("WayVNC"))
        assertEquals(false, Clipboard.isX11vnc("WayVNC"))
        assertEquals(false, Clipboard.passesBytesThrough("KONTOR-PC"))
        assertEquals(false, Clipboard.passesBytesThrough("pc ( 192.168.1.2 ) - service mode"))
    }

    @Test fun ødelagtUtklippAvvisesUtenKrasj() {
        assertEquals(null, Clipboard.unpack(byteArrayOf(1, 2, 3, 4), 0))
        assertEquals(null, Clipboard.unpack(Clipboard.pack("hei").copyOf(6), 0))
        assertEquals(null, Clipboard.unpack(Clipboard.pack("x".repeat(Clipboard.MAX_BYTES + 1)), 0))
    }

    private fun tight(w: Int, h: Int, vararg data: Int): IntArray {
        val fb = Framebuffer(w, h)
        TightDecoder(null).decode(RfbInput(ByteArrayInputStream(ByteArray(data.size) { data[it].toByte() })), fb, 0, 0, w, h)
        return IntArray(w * h) { fb.pixels[it] and 0xFFFFFF }
    }

    @Test fun tightFargerOgFiltre() {
        assertArrayEquals(intArrayOf(0x010203, 0x010203), tight(2, 1, 0x80, 1, 2, 3))
        assertArrayEquals(intArrayOf(0x0A0B0C, 0x010203), tight(2, 1, 0x00, 10, 11, 12, 1, 2, 3))
        // Palett med to farger: én bit per piksel
        assertArrayEquals(intArrayOf(0x000001, 0x000002, 0x000001), tight(3, 1, 0x40, 1, 1, 0, 0, 1, 0, 0, 2, 0x40))
        // Gradient: andre piksel er avviket fra den første
        assertArrayEquals(intArrayOf(0x0A0A0A, 0x0B0A09), tight(2, 1, 0x40, 2, 10, 10, 10, 1, 0, 255))
    }

    @Test fun ugyldigTightAvvises() {
        assertThrows(RfbException::class.java) { tight(1, 1, 0xF0) }
        assertThrows(RfbException::class.java) { tight(1, 1, 0x90, 2, 0, 0) }
        assertThrows(RfbException::class.java) { tight(1, 1, 0x40, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 9) }
    }

    @Test fun sikkerhetskopiKreverRiktigPassord() {
        val file = Backup.seal("Blåbær €", "langt passord")
        assertEquals("Blåbær €", Backup.open(file, "langt passord"))
        assertEquals(null, Backup.open(file, "feil passord"))
        assertEquals(null, Backup.open(file.dropLast(9), "langt passord"))
        assertEquals(null, Backup.open("noe annet", "x"))
        assertEquals(false, file.contains("Bl"+"åbær"))
    }

    @Test fun versjonerOgNyheter() {
        assertEquals(true, Versions.isNewer("0.10.0", "0.9.3"))
        assertEquals(false, Versions.isNewer("v0.9.0", "0.9.0"))
        assertEquals(false, Versions.isNewer("0.8.9", "0.9"))
        assertEquals("### Nytt\n- B", Versions.notes("# Logg\n\n## [0.2.0] – dato\n\n### Nytt\n- B\n\n## [0.1.0]\n- A", "0.2.0"))
    }

    @Test fun overlappendeKopiNedoverØdeleggerIkkeKilden() {
        val fb = Framebuffer(1, 4)
        for (i in 0..3) fb.pixels[i] = i
        fb.copy(0, 0, 0, 1, 1, 3)
        assertArrayEquals(intArrayOf(0, 0, 1, 2), fb.pixels)
    }

    @Test fun urimeligSkjermstørrelseAvvises() {
        assertThrows(RfbException::class.java) { Framebuffer.create(0, 100) }
        assertThrows(RfbException::class.java) { Framebuffer.create(16384, 16384) }
    }
}
