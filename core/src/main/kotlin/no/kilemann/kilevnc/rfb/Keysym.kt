package no.kilemann.kilevnc.rfb

/** X11-keysymer, som RFB bruker for tastetrykk. */
object Keysym {
    const val BACKSPACE = 0xFF08
    const val TAB = 0xFF09
    const val ENTER = 0xFF0D
    const val ESCAPE = 0xFF1B
    const val HOME = 0xFF50
    const val LEFT = 0xFF51
    const val UP = 0xFF52
    const val RIGHT = 0xFF53
    const val DOWN = 0xFF54
    const val PAGE_UP = 0xFF55
    const val PAGE_DOWN = 0xFF56
    const val END = 0xFF57
    const val INSERT = 0xFF63
    const val DELETE = 0xFFFF
    const val SHIFT = 0xFFE1
    const val CTRL = 0xFFE3
    const val ALT = 0xFFE9
    const val SUPER = 0xFFEB
    fun f(n: Int) = 0xFFBE + n - 1

    fun ofChar(codePoint: Int): Int = when (codePoint) {
        '\n'.code, '\r'.code -> ENTER
        '\t'.code -> TAB
        8 -> BACKSPACE
        in 0x20..0x7E, in 0xA0..0xFF -> codePoint // Latin-1, inkludert æøå
        else -> 0x01000000 or codePoint
    }
}

object Button {
    const val LEFT = 1
    const val MIDDLE = 2
    const val RIGHT = 4
    const val WHEEL_UP = 8
    const val WHEEL_DOWN = 16
}
