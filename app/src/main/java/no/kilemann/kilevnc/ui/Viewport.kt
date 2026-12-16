package no.kilemann.kilevnc.ui

/** Regner mellom fingerposisjon og piksler på den andre maskinen. Ren Kotlin, så den kan enhetstestes. */
class Viewport {
    var viewW = 0f; private set
    var viewH = 0f; private set
    var imgW = 0; private set
    var imgH = 0; private set
    var scale = 1f; private set
    var left = 0f; private set
    var top = 0f; private set

    /** Høyden uten tastatur. Tastaturet skal dekke noe av skjermen, ikke krympe den. */
    private var fullH = 0f
    /** Sant til brukeren zoomer selv. */
    private var auto = true

    private fun fitFor(h: Float) = if (imgW == 0 || viewW == 0f || h == 0f) 1f else minOf(viewW / imgW, h / imgH)
    /** Viser hele bildet i plassen som er ledig akkurat nå. */
    private val fit get() = fitFor(viewH)

    /** Sant når noe av bildet ligger utenfor kanten, enten på grunn av zoom eller tastatur. */
    val zoomed get() = imgW * scale > viewW * 1.01f || imgH * scale > viewH * 1.01f

    fun setView(w: Float, h: Float) { if (w != viewW || h != viewH) keep { viewW = w; viewH = h } }
    fun setFullHeight(h: Float) { if (h != fullH) keep { fullH = h } }
    fun setImage(w: Int, h: Int) { if (w != imgW || h != imgH) { imgW = w; imgH = h; reset() } }

    /** Beholder zoomen når f.eks. tastaturet åpnes. */
    private fun keep(change: () -> Unit) { change(); if (auto) reset() else clamp() }

    fun reset() { auto = true; scale = fitFor(maxOf(viewH, fullH)); clamp() }
    /** «Tilpass»: hele bildet, også når tastaturet er åpent. */
    fun showAll() { reset(); scale = fit; clamp() }

    fun zoom(factor: Float, fx: Float, fy: Float) {
        auto = false
        val x = (fx - left) / scale
        val y = (fy - top) / scale
        scale = (scale * factor).coerceIn(fit, maxOf(fit, MAX))
        left = fx - x * scale
        top = fy - y * scale
        clamp()
    }

    fun pan(dx: Float, dy: Float) { left += dx; top += dy; clamp() }

    fun imageX(x: Float) = ((x - left) / scale).toInt().coerceIn(0, maxOf(0, imgW - 1))
    fun imageY(y: Float) = ((y - top) / scale).toInt().coerceIn(0, maxOf(0, imgH - 1))

    /** Flytter utsnittet så punktet er synlig med litt luft rundt. Brukes i styreplatemodus. */
    fun reveal(ix: Float, iy: Float) {
        val mx = viewW * 0.15f
        val my = viewH * 0.15f
        val sx = left + ix * scale
        val sy = top + iy * scale
        if (sx < mx) left += mx - sx else if (sx > viewW - mx) left -= sx - (viewW - mx)
        if (sy < my) top += my - sy else if (sy > viewH - my) top -= sy - (viewH - my)
        clamp()
    }

    private fun clamp() {
        scale = maxOf(scale, fit)
        val w = imgW * scale
        val h = imgH * scale
        left = if (w <= viewW) (viewW - w) / 2 else left.coerceIn(viewW - w, 0f)
        top = if (h <= viewH) (viewH - h) / 2 else top.coerceIn(viewH - h, 0f)
    }

    private companion object { const val MAX = 6f }
}

/**
 * Hvor mye en fingerbevegelse på styreplaten forstørres. [speed] er brukerens valg. Rolige bevegelser følger
 * det nøyaktig, mens raske sveip går opptil 2,5 ganger lenger. [dpPerMs] er farten til fingeren.
 */
fun pointerGain(speed: Float, dpPerMs: Float) = speed * (1f + (dpPerMs - 0.4f).coerceIn(0f, 1.5f))
