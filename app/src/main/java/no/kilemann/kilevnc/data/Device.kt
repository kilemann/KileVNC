package no.kilemann.kilevnc.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import no.kilemann.kilevnc.rfb.Quality
import org.json.JSONArray
import org.json.JSONObject

data class Device(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val port: Int = 5900,
    val username: String = "",
    val password: String = "",
    /** Fingeravtrykk til serverens nøkkel fra første tilkobling (bare RSA-AES). */
    val serverKey: String? = null,
    /** Noen servere tegner pekeren inn i bildet selv, f.eks. wayvnc med --render-cursor. Da skal ikke appen tegne en til. */
    val hideCursor: Boolean = false,
    val quality: Quality = Quality.SHARP,
)

/** Lagrer enhetene på telefonen. Passord krypteres med en nøkkel som aldri forlater Android Keystore. */
class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("enheter", Context.MODE_PRIVATE)

    fun load(): List<Device> = parse(prefs.getString("liste", "[]")!!, ::decrypt)

    fun save(devices: List<Device>) = prefs.edit().putString("liste", write(devices, ::encrypt)).apply()

    /** Med passord i klartekst. Skal bare brukes som innhold i en kryptert sikkerhetskopi. */
    fun export(devices: List<Device>) = write(devices) { it }
    fun import(json: String): List<Device> = parse(json) { it }

    private fun parse(json: String, password: (String) -> String): List<Device> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Device(
                id = o.getString("id"), name = o.getString("navn"), host = o.getString("adresse"), port = o.getInt("port"),
                username = o.optString("bruker"), password = password(o.optString("passord")),
                serverKey = o.optString("noekkel").ifEmpty { null }, hideCursor = o.optBoolean("skjulpeker"),
                quality = Quality.entries.firstOrNull { it.name == o.optString("kvalitet") } ?: Quality.SHARP,
            )
        }
    }

    private fun write(devices: List<Device>, password: (String) -> String): String {
        val arr = JSONArray()
        devices.forEach { d ->
            arr.put(JSONObject().put("id", d.id).put("navn", d.name).put("adresse", d.host).put("port", d.port)
                .put("bruker", d.username).put("passord", password(d.password)).put("noekkel", d.serverKey ?: "")
                .put("skjulpeker", d.hideCursor).put("kvalitet", d.quality.name))
        }
        return arr.toString()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(s: String): String {
        if (s.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    /** Går nøkkelen tapt, beholdes enheten uten passord i stedet for at hele listen forsvinner. */
    private fun decrypt(s: String): String {
        if (s.isEmpty()) return ""
        return try {
            val b = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12))
        } catch (e: GeneralSecurityException) {
            ""
        } catch (e: IllegalArgumentException) {
            ""
        }
    }

    private companion object { const val ALIAS = "kilevnc-passord" }
}
