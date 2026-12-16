package no.kilemann.kilevnc.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import no.kilemann.kilevnc.data.Session
import no.kilemann.kilevnc.rfb.Button
import kotlin.math.abs

/**
 * Fjernskjermen med et flytende musepanel over. Begge er vanlige Android-flater i samme ramme, fordi Android
 * da gir hver av dem sine egne fingre: én finger kan holde venstre knapp mens en annen drar på skjermen.
 */
class RemoteFrame(context: Context, session: Session, private val onPadMoved: (Float, Float) -> Unit) : FrameLayout(context) {
    val remote = RemoteView(context, session, interactive = true)
    private val pad = MousePad(context, session, ::dragPad) { onPadMoved(padX, padY) }

    /** Plassering som andel av ledig plass, så panelet havner riktig også når skjermen roteres. */
    var padX = 1f
    var padY = 1f

    var padVisible: Boolean
        get() = pad.visibility == View.VISIBLE
        set(v) {
            if (v == padVisible) return
            if (!v) pad.release()
            pad.visibility = if (v) View.VISIBLE else View.GONE
        }

    init {
        addView(remote, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(pad, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT))
        pad.visibility = View.GONE
    }

    private fun freeX() = maxOf(1f, (width - pad.width).toFloat())
    private fun freeY() = maxOf(1f, (height - pad.height).toFloat())

    private fun place() {
        pad.translationX = padX * freeX()
        pad.translationY = if (height > pad.height) padY * freeY() else 0f
    }

    private fun dragPad(dx: Float, dy: Float) {
        padX = (padX + dx / freeX()).coerceIn(0f, 1f)
        padY = (padY + dy / freeY()).coerceIn(0f, 1f)
        place()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        place()
    }
}

/** Tegnet som en mus: venstre knapp, hjul, høyre knapp, og et håndtak nederst for å flytte panelet. */
@SuppressLint("ViewConstructor")
private class MousePad(
    context: Context, session: Session, onDrag: (Float, Float) -> Unit, onDropped: () -> Unit,
) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val left = PadButton(context, session, Button.LEFT, "Venstre museknapp")
    private val right = PadButton(context, session, Button.RIGHT, "Høyre museknapp")
    private val wheel = PadWheel(context, session)

    init {
        orientation = VERTICAL
        contentDescription = "Musepanel"
        fun size(w: Int, h: Int) = LayoutParams((w * dp).toInt(), (h * dp).toInt())
        val row = LinearLayout(context)
        row.addView(left, size(62, 88))
        row.addView(wheel, size(48, 88))
        row.addView(right, size(62, 88))
        addView(row)
        addView(PadHandle(context, onDrag, onDropped), size(172, 40))
    }

    fun release() { left.release(); right.release(); wheel.release() }

    override fun onDetachedFromWindow() { release(); super.onDetachedFromWindow() }
}

/** Felles tegning: litt gjennomsiktig, så skjermen bak fortsatt kan skimtes. */
private abstract class PadPart(context: Context) : View(context) {
    protected val dp = resources.displayMetrics.density
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    init { isClickable = true }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        invalidate() // Egen tegning må oppdateres selv når knappen trykkes og slippes
    }

    /** Hjørner i rekkefølgen oppe til venstre, oppe til høyre, nede til høyre, nede til venstre. */
    protected fun body(canvas: Canvas, tl: Float, tr: Float, br: Float, bl: Float) {
        rect.set(dp, dp, width - dp, height - dp)
        path.reset()
        path.addRoundRect(rect, floatArrayOf(tl, tl, tr, tr, br, br, bl, bl).map { it * dp }.toFloatArray(), Path.Direction.CW)
        paint.style = Paint.Style.FILL
        paint.color = if (isPressed) ACCENT else BODY
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = EDGE
        canvas.drawPath(path, paint)
    }

    protected fun mark() { paint.style = Paint.Style.FILL; paint.color = if (isPressed) DARK else LIGHT }

    protected companion object {
        const val BODY = 0xD91F2A2E.toInt()
        const val EDGE = 0xFF5C6E73.toInt()
        const val ACCENT = 0xF24FD1B5.toInt()
        const val LIGHT = 0xFFE3E8EA.toInt()
        const val DARK = 0xFF00201A.toInt()
    }
}

/** Knappen er nede på maskinen nøyaktig så lenge fingeren er på den. */
@SuppressLint("ViewConstructor")
private class PadButton(context: Context, private val session: Session, private val button: Int, label: String) : PadPart(context) {
    init { contentDescription = label }

    fun release() { if (isPressed) { isPressed = false; session.holdButton(button, false) } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                isPressed = true
                session.holdButton(button, true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    /** Brukes av skjermlesere. */
    override fun performClick(): Boolean { session.click(button); return super.performClick() }

    override fun onDraw(canvas: Canvas) {
        val isLeft = button == Button.LEFT
        body(canvas, if (isLeft) 30f else 4f, if (isLeft) 4f else 30f, 4f, 4f)
        mark()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 13 * dp
        canvas.drawText(if (isLeft) "Venstre" else "Høyre", width / 2f, height / 2f + 5 * dp, paint)
    }
}

/** Trykk øverst eller nederst for ett hakk, hold for å fortsette, eller dra som på et ekte hjul. */
@SuppressLint("ViewConstructor")
private class PadWheel(context: Context, private val session: Session) : PadPart(context) {
    private var up = false
    private var dragged = false
    private var lastY = 0f
    private val arrow = Path()

    init { contentDescription = "Rullehjul" }

    private val repeat = object : Runnable {
        override fun run() { scroll(); postDelayed(this, 90) }
    }

    private fun scroll() = session.click(if (up) Button.WHEEL_UP else Button.WHEEL_DOWN)

    fun release() { removeCallbacks(repeat); isPressed = false }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true; dragged = false; lastY = e.y
                up = e.y < height / 2
                postDelayed(repeat, 350)
            }
            MotionEvent.ACTION_MOVE -> {
                val step = 12 * dp
                while (abs(e.y - lastY) >= step) {
                    removeCallbacks(repeat)
                    dragged = true
                    up = e.y < lastY
                    lastY += if (up) -step else step
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    scroll()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!dragged && e.eventTime - e.downTime < 350) { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); scroll() }
                release()
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        body(canvas, 4f, 4f, 4f, 4f)
        mark()
        for (dir in intArrayOf(-1, 1)) {
            val y = height / 2f + dir * 28 * dp
            arrow.reset()
            arrow.moveTo(width / 2f - 8 * dp, y - dir * 4 * dp)
            arrow.lineTo(width / 2f + 8 * dp, y - dir * 4 * dp)
            arrow.lineTo(width / 2f, y + dir * 6 * dp)
            arrow.close()
            canvas.drawPath(arrow, paint)
        }
        for (i in -1..1) canvas.drawRoundRect(width / 2f - 7 * dp, height / 2f + (i * 7 - 1) * dp, width / 2f + 7 * dp, height / 2f + (i * 7 + 1) * dp, dp, dp, paint)
    }
}

@SuppressLint("ViewConstructor")
private class PadHandle(context: Context, private val onDrag: (Float, Float) -> Unit, private val onDropped: () -> Unit) : PadPart(context) {
    private var lastX = 0f
    private var lastY = 0f

    init { contentDescription = "Flytt musepanelet" }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // rawX/rawY, fordi panelet flytter seg under fingeren
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> isPressed = true
            MotionEvent.ACTION_MOVE -> onDrag(e.rawX - lastX, e.rawY - lastY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { isPressed = false; onDropped() }
        }
        lastX = e.rawX; lastY = e.rawY
        return true
    }

    override fun onDraw(canvas: Canvas) {
        body(canvas, 4f, 4f, 20f, 20f)
        mark()
        for (i in -2..2) canvas.drawCircle(width / 2f + i * 10 * dp, height / 2f, 2 * dp, paint)
    }
}
