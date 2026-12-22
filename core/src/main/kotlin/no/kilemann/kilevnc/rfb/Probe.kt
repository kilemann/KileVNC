package no.kilemann.kilevnc.rfb

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Svaret fra en sjekk av om en maskin er klar. */
sealed interface ProbeResult {
    /** Innlogging virket. [ms] er tiden fram til innlogget. */
    data class Ready(val ms: Long) : ProbeResult
    /** Maskinen svarer, men passordet eller brukernavnet er feil. */
    data object WrongPassword : ProbeResult
    /** Krypteringsnøkkelen er en annen enn sist. */
    data object KeyChanged : ProbeResult
    /** Noe svarer på porten, men det er ikke en VNC-server. */
    data object NotVnc : ProbeResult
    /** Maskinen er på, men ingen VNC-server lytter på porten. */
    data object Refused : ProbeResult
    /** Ingen svar: av, i dvale eller utenfor nettet. */
    data object NoAnswer : ProbeResult
    data object UnknownHost : ProbeResult
    data class Problem(val message: String) : ProbeResult
}

object Probe {
    /**
     * Logger inn og kobler fra med en gang, uten å hente bilde.
     *
     * Å bare åpne porten er ikke nok: TigerVNC teller alle tilkoblinger som lukkes før innlogging som
     * mislykkede forsøk, og stenger ute etter fem. En fullført innlogging nullstiller derimot telleren.
     * Blokkerer i opptil noen sekunder, så kall den fra en egen tråd.
     */
    fun check(config: RfbConfig): ProbeResult {
        val done = CountDownLatch(1)
        val failure = AtomicReference<RfbException?>(null)
        val ms = AtomicLong(-1)
        val start = System.nanoTime()
        RfbClient(config.copyForProbe(), object : RfbListener {
            override fun onConnected(name: String, securityType: Int) { ms.set((System.nanoTime() - start) / 1_000_000) }
            override fun onClosed(error: RfbException?) { failure.set(error); done.countDown() }
        }).start()
        done.await(config.connectTimeoutMs * 3L + 2_000, TimeUnit.MILLISECONDS)
        if (ms.get() >= 0) return ProbeResult.Ready(ms.get())
        val e = failure.get() ?: return ProbeResult.NoAnswer
        return when (e.kind) {
            RfbException.Kind.AUTH -> ProbeResult.WrongPassword
            RfbException.Kind.KEY_CHANGED -> ProbeResult.KeyChanged
            RfbException.Kind.NOT_VNC -> ProbeResult.NotVnc
            RfbException.Kind.REFUSED -> ProbeResult.Refused
            RfbException.Kind.NO_ANSWER -> ProbeResult.NoAnswer
            RfbException.Kind.UNKNOWN_HOST -> ProbeResult.UnknownHost
            RfbException.Kind.OTHER -> ProbeResult.Problem(e.message ?: "Ukjent feil")
        }
    }

    private fun RfbConfig.copyForProbe() = RfbConfig(
        host, port, username, password, trustKey, encodings, securityTypes = securityTypes,
        connectTimeoutMs = minOf(connectTimeoutMs, 3_000), probeOnly = true,
    )
}
