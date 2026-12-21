package no.kilemann.kilevnc.rfb

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object SecurityType {
    const val NONE = 1
    const val VNC_AUTH = 2
    const val RA2 = 5
    const val RA2_NE = 6
    const val RA2_256 = 129
    const val RA2_NE_256 = 130

    /** Beste alternativ først: full kryptering, så kryptert innlogging, så vanlig passord. */
    val PREFERRED = listOf(RA2_256, RA2, RA2_NE_256, RA2_NE, VNC_AUTH, NONE)

    fun name(t: Int) = when (t) {
        NONE -> "ingen innlogging"
        VNC_AUTH -> "VNC-passord"
        RA2, RA2_256 -> "RSA-AES"
        RA2_NE, RA2_NE_256 -> "RSA-AES (kun innlogging)"
        16 -> "Tight"
        18 -> "TLS"
        19 -> "VeNCrypt"
        30 -> "Apple"
        113 -> "MS-Logon II"
        else -> "type $t"
    }

    fun encryptsSession(t: Int) = t == RA2 || t == RA2_256
}

object VncAuth {
    /** Klassisk VNC-passord: bare de 8 første tegnene brukes, og bitene i hver nøkkelbyte er speilvendt. */
    fun response(password: String, challenge: ByteArray): ByteArray {
        val pw = password.toByteArray(Charsets.ISO_8859_1)
        val k = ByteArray(8) { i ->
            if (i < pw.size) (Integer.reverse(pw[i].toInt() and 0xFF) ushr 24).toByte() else 0
        }
        // 3DES med tre like nøkler er det samme som DES, og finnes på alle Android-versjoner
        val c = Cipher.getInstance("DESede/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k + k + k, "DESede"))
        return c.doFinal(challenge)
    }
}

/** AES-EAX med løpende teller som nonce, slik RSA-AES i RFB bruker det. */
class AesEax(key: ByteArray) {
    private val keySpec = SecretKeySpec(key, "AES")
    private val cbc = Cipher.getInstance("AES/CBC/NoPadding")
    private val ctr = Cipher.getInstance("AES/CTR/NoPadding")
    private val zero = IvParameterSpec(ByteArray(16))
    private val k1: ByteArray
    private val k2: ByteArray
    private val counter = ByteArray(16)

    init {
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, keySpec)
        k1 = dbl(ecb.doFinal(ByteArray(16)))
        k2 = dbl(k1)
    }

    private fun dbl(a: ByteArray): ByteArray {
        val r = ByteArray(16)
        for (i in 0..15) {
            val next = if (i < 15) (a[i + 1].toInt() and 0xFF) ushr 7 else 0
            r[i] = ((a[i].toInt() shl 1) or next).toByte()
        }
        if (a[0] < 0) r[15] = (r[15].toInt() xor 0x87).toByte()
        return r
    }

    private fun omac(tag: Int, data: ByteArray, len: Int = data.size): ByteArray {
        val total = 16 + len
        val b = ByteArray((total + 15) / 16 * 16)
        b[15] = tag.toByte()
        System.arraycopy(data, 0, b, 16, len)
        val last = b.size - 16
        val k = if (total % 16 == 0) k1 else { b[total] = 0x80.toByte(); k2 }
        for (i in 0..15) b[last + i] = (b[last + i].toInt() xor k[i].toInt()).toByte()
        cbc.init(Cipher.ENCRYPT_MODE, keySpec, zero)
        val o = cbc.doFinal(b)
        return o.copyOfRange(o.size - 16, o.size)
    }

    private fun crypt(n: ByteArray, data: ByteArray, len: Int): ByteArray {
        ctr.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(n))
        return ctr.doFinal(data, 0, len)
    }

    private fun tag(n: ByteArray, header: ByteArray, cipher: ByteArray, len: Int): ByteArray {
        val h = omac(1, header)
        val c = omac(2, cipher, len)
        return ByteArray(16) { (n[it].toInt() xor h[it].toInt() xor c[it].toInt()).toByte() }
    }

    private fun step() {
        for (i in 0..15) { counter[i]++; if (counter[i] != 0.toByte()) return }
    }

    fun seal(header: ByteArray, plain: ByteArray, nonce: ByteArray = counter): ByteArray {
        val n = omac(0, nonce)
        val c = crypt(n, plain, plain.size)
        val t = tag(n, header, c, c.size)
        step()
        return c + t
    }

    /** [data] er chiffertekst fulgt av 16 byte kontrollsum. */
    fun open(header: ByteArray, data: ByteArray): ByteArray {
        val len = data.size - 16
        val n = omac(0, counter)
        val t = tag(n, header, data, len)
        if (!MessageDigest.isEqual(t, data.copyOfRange(len, data.size)))
            throw RfbException("Kryptert melding fra serveren er skadet eller endret underveis")
        step()
        return crypt(n, data, len)
    }
}

private class EaxInput(private val src: InputStream, key: ByteArray) : InputStream() {
    private val eax = AesEax(key)
    private var cur = ByteArray(0)
    private var pos = 0

    private fun exact(b: ByteArray) {
        var o = 0
        while (o < b.size) {
            val n = src.read(b, o, b.size - o)
            if (n < 0) throw EOFException("Serveren lukket forbindelsen")
            o += n
        }
    }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos == cur.size) {
            val head = ByteArray(2)
            exact(head)
            val body = ByteArray((((head[0].toInt() and 0xFF) shl 8) or (head[1].toInt() and 0xFF)) + 16)
            exact(body)
            cur = eax.open(head, body)
            pos = 0
        }
        val n = minOf(len, cur.size - pos)
        System.arraycopy(cur, pos, b, off, n)
        pos += n
        return n
    }

    override fun close() = src.close()
}

private class EaxOutput(private val dst: OutputStream, key: ByteArray) : OutputStream() {
    private val eax = AesEax(key)
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        var o = off
        while (o < off + len) {
            val n = minOf(8192, off + len - o)
            val head = byteArrayOf((n shr 8).toByte(), n.toByte())
            dst.write(head + eax.seal(head, b.copyOfRange(o, o + n)))
            o += n
        }
    }
    override fun flush() = dst.flush()
    override fun close() = dst.close()
}

/**
 * RSA-AES («RA2»): standard i wayvnc på Raspberry Pi OS, og støttet av TigerVNC.
 * Nøkkelen til serveren sammenlignes med den vi så sist, slik SSH gjør.
 */
internal class Ra2(private val type: Int) {
    private companion object {
        /** Å lage en RSA-nøkkel tar tid på telefon, så én nøkkel brukes så lenge appen kjører. Øktnøklene er nye hver gang. */
        val clientKeys by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    }

    private val is256 = type == SecurityType.RA2_256 || type == SecurityType.RA2_NE_256
    private val keySize = if (is256) 32 else 16
    private val rng = SecureRandom()

    private fun hash(vararg parts: ByteArray): ByteArray {
        val d = MessageDigest.getInstance(if (is256) "SHA-256" else "SHA-1")
        parts.forEach(d::update)
        return d.digest()
    }

    private fun fixed(v: BigInteger, size: Int): ByteArray {
        val a = v.toByteArray()
        val r = ByteArray(size)
        val n = minOf(a.size, size)
        System.arraycopy(a, a.size - n, r, size - n, n)
        return r
    }

    /** Returnerer strømmen som skal brukes til sending videre. */
    fun authenticate(inp: RfbInput, out: OutputStream, user: String, password: String, trustKey: (String) -> Boolean): OutputStream {
        // 1. Nøkkelutveksling
        val bits = inp.i32()
        if (bits !in 1024..8192) throw RfbException("Serverens RSA-nøkkel har ugyldig lengde ($bits bit)", retry = false)
        val bytes = (bits + 7) / 8
        val mod = inp.bytes(bytes)
        val exp = inp.bytes(bytes)
        val serverKey = Msg().i32(bits).raw(mod).raw(exp).toByteArray()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(serverKey).take(16)
            .joinToString(":") { "%02x".format(it) }
        if (!trustKey(fingerprint))
            throw RfbException("Serverens krypteringsnøkkel er ikke den samme som sist. Har du installert maskinen på nytt, kan du godta den nye nøkkelen.", retry = false, kind = RfbException.Kind.KEY_CHANGED)

        val pair = clientKeys
        val pub = pair.public as RSAPublicKey
        val clientKey = Msg().i32(2048).raw(fixed(pub.modulus, 256)).raw(fixed(pub.publicExponent, 256)).toByteArray()
        out.write(clientKey)

        // 2. Hver side sender et tilfeldig tall kryptert med den andres nøkkel
        val clientRandom = ByteArray(keySize).also(rng::nextBytes)
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        val remote = try {
            KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, mod), BigInteger(1, exp)))
        } catch (e: java.security.GeneralSecurityException) {
            throw RfbException("Serverens RSA-nøkkel er ugyldig", retry = false, cause = e)
        }
        rsa.init(Cipher.ENCRYPT_MODE, remote)
        val sealed = rsa.doFinal(clientRandom)
        Msg().u16(sealed.size).raw(sealed).sendTo(out)

        val n = inp.u16()
        if (n != 256) throw RfbException("Uventet svar under kryptert innlogging")
        rsa.init(Cipher.DECRYPT_MODE, pair.private)
        val serverRandom = rsa.doFinal(inp.bytes(n))
        if (serverRandom.size != keySize) throw RfbException("Uventet svar under kryptert innlogging")

        val sendKey = hash(serverRandom, clientRandom).copyOf(keySize)
        val recvKey = hash(clientRandom, serverRandom).copyOf(keySize)
        val secOut = EaxOutput(out, sendKey)
        lateinit var rawIn: InputStream
        inp.switchTo { rawIn = it; EaxInput(it, recvKey) }

        // 3. Begge beviser at nøkkelutvekslingen ikke er endret av noen i midten
        secOut.write(hash(clientKey, serverKey)); secOut.flush()
        if (!MessageDigest.isEqual(inp.bytes(if (is256) 32 else 20), hash(serverKey, clientKey)))
            throw RfbException("Nøkkelutvekslingen stemmer ikke. Noen kan ha endret trafikken underveis.", retry = false)

        // 4. Innlogging
        val credentials = Msg()
        when (inp.u8()) {
            1 -> {
                if (user.isEmpty()) throw RfbException("Denne maskinen krever både brukernavn og passord", retry = false, kind = RfbException.Kind.AUTH)
                val u = user.toByteArray(); credentials.u8(u.size.coerceAtMost(255)).raw(u.copyOf(u.size.coerceAtMost(255)))
            }
            2 -> credentials.u8(0)
            else -> throw RfbException("Ukjent innloggingstype fra serveren", retry = false)
        }
        val p = password.toByteArray().let { it.copyOf(it.size.coerceAtMost(255)) }
        credentials.u8(p.size).raw(p).sendTo(secOut)

        if (SecurityType.encryptsSession(type)) return secOut
        // «Kun innlogging»: resten av økten går ukryptert
        inp.switchTo { rawIn }
        return out
    }
}
