package no.kilemann.kilevnc.rfb

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sikkerhetskopi beskyttet med et passord brukeren velger. Nøkkelen i Android Keystore kan ikke flyttes til en
 * annen enhet, så filen trenger sin egen. Format: «KILEVNC1», linjeskift, Base64 av salt + iv + chiffertekst.
 */
object Backup {
    private const val HEADER = "KILEVNC1"
    private const val ROUNDS = 310_000

    /** Tar rundt et sekund på et nettbrett med vilje, så gjetting blir dyrt. Kall den utenfor UI-tråden. */
    private fun key(password: String, salt: ByteArray) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded, "AES")

    fun seal(content: String, password: String): String {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        c.updateAAD(HEADER.toByteArray())
        return HEADER + "\n" + Base64.getMimeEncoder().encodeToString(salt + iv + c.doFinal(content.toByteArray())) + "\n"
    }

    fun isBackup(file: String) = file.startsWith(HEADER)

    /** Null ved feil passord eller skadet fil; de to kan ikke skilles fra hverandre. */
    fun open(file: String, password: String): String? = try {
        val b = Base64.getMimeDecoder().decode(file.substringAfter('\n'))
        if (!isBackup(file) || b.size < 44) null
        else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(password, b.copyOf(16)), GCMParameterSpec(128, b, 16, 12))
            c.updateAAD(HEADER.toByteArray())
            String(c.doFinal(b, 28, b.size - 28))
        }
    } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null }
}

object Versions {
    /** Sant hvis [remote] er nyere enn [local] (MAJOR.MINOR.PATCH, eventuelt med «v» foran). */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(s: String) = s.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val r = parts(remote); val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Avsnittet for [version] i endringsloggen. */
    fun notes(changelog: String, version: String): String =
        changelog.substringAfter("\n## [$version]", "").substringAfter('\n', "").substringBefore("\n## ").trim()
}
