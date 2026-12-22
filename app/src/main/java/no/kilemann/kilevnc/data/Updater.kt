package no.kilemann.kilevnc.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import no.kilemann.kilevnc.rfb.Versions
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val notes: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Henter nye versjoner fra GitHub. Metodene blokkerer, så kall dem utenfor UI-tråden. */
class Updater(private val context: Context) {
    private val repo = "https://github.com/kilemann/KileVNC"

    private fun open(url: String, follow: Boolean = true) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        instanceFollowRedirects = follow
        setRequestProperty("User-Agent", "KileVNC-Android")
    }

    /** «releases/latest» videresender til nyeste versjon. Det unngår GitHub-API-et, som har en lav grense per IP-adresse. */
    fun latest(): Release {
        val c = open("$repo/releases/latest", follow = false)
        val version = try {
            c.getHeaderField("Location")?.substringAfter("/releases/tag/v", "")?.takeIf { Regex("\\d+(\\.\\d+)+").matches(it) }
                ?: throw IOException("Uventet svar fra GitHub (${c.responseCode})")
        } finally { c.disconnect() }
        val notes = try {
            val n = open("https://raw.githubusercontent.com/kilemann/KileVNC/v$version/CHANGELOG.md")
            try { Versions.notes(n.inputStream.bufferedReader().use { it.readText() }, version) } finally { n.disconnect() }
        } catch (e: IOException) { "" } // Oppdateringen virker uten listen over nyheter
        return Release(version, notes)
    }

    fun download(r: Release, onProgress: (Float) -> Unit): File {
        val target = File(context.cacheDir, "oppdatering.apk")
        val c = open("$repo/releases/download/v${r.version}/KileVNC.apk")
        try {
            if (c.responseCode != 200) throw IOException("Nedlasting feilet (${c.responseCode})")
            val total = c.contentLengthLong
            var done = 0L
            c.inputStream.use { inp ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Nedlastingen ble avbrutt")
        } finally { c.disconnect() }
        return target
    }

    fun canInstall() = context.packageManager.canRequestPackageInstalls()

    /** Android kontrollerer at den nye versjonen er signert med samme nøkkel som den som er installert. */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) // Android avgjør selv om det tillates
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val reply = Intent(context, InstallReceiver::class.java)
            s.commit(PendingIntent.getBroadcast(context, id, reply, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
        }
    }
}

/** Får svaret fra Android, og viser bekreftelsen når den kreves. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                onFailure?.invoke()
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED)
                    Toast.makeText(context, "Oppdateringen feilet: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "ukjent feil"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        /** Settes av appen, så knappen kan brukes igjen etter et avbrudd. */
        var onFailure: (() -> Unit)? = null
    }
}
