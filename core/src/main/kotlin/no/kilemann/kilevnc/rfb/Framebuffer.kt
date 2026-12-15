package no.kilemann.kilevnc.rfb

/** Skjermbildet som ARGB-piksler. Lås på objektet ved lesing og skriving fra ulike tråder. */
class Framebuffer(val width: Int, val height: Int) {
    val pixels = IntArray(width * height) { OPAQUE }

    fun fill(x: Int, y: Int, w: Int, h: Int, c: Int) {
        for (r in y until y + h) {
            val o = r * width + x
            java.util.Arrays.fill(pixels, o, o + w, c)
        }
    }

    fun copy(sx: Int, sy: Int, dx: Int, dy: Int, w: Int, h: Int) {
        // Radrekkefølgen må snus når området flyttes nedover, ellers overskrives kilden
        val rows = if (dy > sy) (h - 1 downTo 0) else (0 until h)
        for (r in rows) {
            System.arraycopy(pixels, (sy + r) * width + sx, pixels, (dy + r) * width + dx, w)
        }
    }

    fun contains(x: Int, y: Int, w: Int, h: Int) =
        x >= 0 && y >= 0 && w >= 0 && h >= 0 && x + w <= width && y + h <= height

    companion object {
        const val OPAQUE = 0xFF shl 24
        private const val MAX_SIDE = 16384
        private const val MAX_PIXELS = 40_000_000L

        fun create(w: Int, h: Int): Framebuffer {
            if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE || w.toLong() * h > MAX_PIXELS)
                throw RfbException("Serveren oppgir en ugyldig skjermstørrelse ($w × $h)", retry = false)
            return Framebuffer(w, h)
        }
    }
}

/** Musepeker sendt fra serveren. (hotX, hotY) er selve pekepunktet. */
class CursorImage(val width: Int, val height: Int, val hotX: Int, val hotY: Int, val argb: IntArray)
