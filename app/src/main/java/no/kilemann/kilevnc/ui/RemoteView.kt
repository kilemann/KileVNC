package no.kilemann.kilevnc.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import no.kilemann.kilevnc.data.Session
import no.kilemann.kilevnc.rfb.Button
import no.kilemann.kilevnc.rfb.CursorImage
import no.kilemann.kilevnc.rfb.Keysym
import kotlin.math.abs
import kotlin.math.hypot

/** Tegner skjermen til en økt. Med [interactive] styrer den også mus og tastatur på maskinen. */
class RemoteView(context: Context, private val session: Session, private val interactive: Boolean) : View(context) {
    var trackpad = false
    /** Pekerfart på styreplaten; 1 følger fingeren. */
    var speed = 1f
    private var lastMove = 0L
    private val vp = Viewport()
    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val viewer: () -> Unit = { postInvalidateOnAnimation() }

    init {
        isFocusable = interactive
        isFocusableInTouchMode = interactive
        keepScreenOn = interactive
        contentDescription = "Skjermen til ${session.device.name}"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        session.viewers.add(viewer)
        if (interactive) session.onTyped = { x, y ->
            post { if (height < fullHeight) { vp.reveal(x.toFloat(), y.toFloat()); invalidate() } }
        }
        if (interactive) post { requestFocus() } // Fysisk tastatur skal virke uten at man trykker først
    }

    override fun onDetachedFromWindow() {
        session.viewers.remove(viewer)
        if (interactive) session.onTyped = null
        removeCallbacks(openKeyboard)
        removeCallbacks(longPress)
        releaseButtons()
        releaseKeys()
        if (interactive) hideKeyboard()
        super.onDetachedFromWindow()
    }

    /** Høyden flaten har når tastaturet er lukket. */
    var fullHeight = 0
        set(v) { if (field != v) { field = v; vp.setFullHeight(v.toFloat()); invalidate() } }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        vp.setView(w.toFloat(), h.toFloat())
        // Tastaturet dekker en del av bildet. Stedet du sist klikket er der du skriver, så det holdes synlig
        if (h < fullHeight) vp.reveal(session.pointerX.toFloat(), session.pointerY.toFloat())
    }

    fun fitScreen() { vp.showAll(); invalidate() }

    // ---- Tegning ----

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val b = session.bitmap ?: return
        vp.setImage(b.width, b.height)
        matrix.setScale(vp.scale, vp.scale)
        matrix.postTranslate(vp.left, vp.top)
        paint.isFilterBitmap = vp.scale < 3f // Skarpe piksler når man zoomer langt inn
        canvas.drawBitmap(b, matrix, paint)
        if (interactive && !session.device.hideCursor) drawCursor(canvas)
    }

    private var cursorSource: CursorImage? = null
    private var cursorBitmap: Bitmap? = null
    private val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(0f, 17f); lineTo(4f, 13f); lineTo(7f, 20f); lineTo(10f, 19f); lineTo(7f, 12f); lineTo(12f, 12f); close()
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawCursor(canvas: Canvas) {
        val c = session.cursor
        if (c !== cursorSource) {
            cursorSource = c
            cursorBitmap = c?.let { Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888) }
        }
        val x = vp.left + session.pointerX * vp.scale
        val y = vp.top + session.pointerY * vp.scale
        val img = cursorBitmap
        if (c != null && img != null) {
            // Pekeren tegnes aldri mindre enn den er på maskinen, ellers blir den borte på telefon
            val s = maxOf(vp.scale, density * 0.6f)
            matrix.setScale(s, s)
            matrix.postTranslate(x - c.hotX * s, y - c.hotY * s)
            canvas.drawBitmap(img, matrix, paint)
        } else if (trackpad) {
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(density, density)
            arrowPaint.style = Paint.Style.FILL; arrowPaint.color = Color.WHITE
            canvas.drawPath(arrow, arrowPaint)
            arrowPaint.style = Paint.Style.STROKE; arrowPaint.strokeWidth = 1.2f; arrowPaint.color = Color.BLACK
            canvas.drawPath(arrow, arrowPaint)
            canvas.restore()
        }
    }

    // ---- Berøring ----

    private var downX = 0f; private var downY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var lastTapEnd = 0L
    private var moved = false
    private var multi = false
    private var multiMoved = false
    private var longFired = false
    private var dragArmed = false
    private var held = 0
    private var wheel = 0f
    private var restX = 0f; private var restY = 0f

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            vp.zoom(d.scaleFactor, d.focusX, d.focusY)
            multiMoved = true
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val longPress = Runnable {
        if (session.heldButtons != 0) return@Runnable // Musepanelet er i bruk
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (!trackpad) moveTo(downX, downY)
        session.click(Button.RIGHT)
    }

    private fun moveTo(x: Float, y: Float) = session.pointer(vp.imageX(x), vp.imageY(y), held)

    private fun releaseButtons() {
        if (held != 0) { held = 0; session.pointer(session.pointerX, session.pointerY, 0) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(e)
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) return mouse(e)
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                lastMove = e.eventTime
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = false; multi = false; multiMoved = false; longFired = false
                wheel = 0f; restX = 0f; restY = 0f
                dragArmed = trackpad && e.eventTime - lastTapEnd < ViewConfiguration.getDoubleTapTimeout()
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                releaseButtons()
                multi = true
                focus(e, -1)
            }
            // Fingeren som løftes, må ut av midtpunktet, ellers hopper bildet
            MotionEvent.ACTION_POINTER_UP -> focus(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> if (multi) twoFingers(e) else oneFinger(e)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (held != 0) releaseButtons()
                else if (multi) {
                    if (!multiMoved && !longFired && e.eventTime - e.downTime < 400) {
                        if (!trackpad) moveTo(downX, downY)
                        session.click(Button.RIGHT)
                    }
                } else if (!moved && !longFired) {
                    if (!trackpad) moveTo(e.x, e.y)
                    session.click()
                    lastTapEnd = e.eventTime
                }
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); releaseButtons() }
        }
        return true
    }

    private fun oneFinger(e: MotionEvent) {
        if (longFired) return
        if (!moved) {
            if (hypot(e.x - downX, e.y - downY) < slop) return
            moved = true
            removeCallbacks(longPress)
            if (!trackpad) { moveTo(downX, downY); held = Button.LEFT; moveTo(downX, downY) }
            else if (dragArmed) { held = Button.LEFT; session.pointer(session.pointerX, session.pointerY, held) }
        }
        if (trackpad) {
            // Brøkdeler spares opp, så langsomme bevegelser blir presise
            val ms = maxOf(1L, e.eventTime - lastMove)
            val gain = pointerGain(speed, hypot(e.x - lastX, e.y - lastY) / density / ms) / vp.scale
            val dx = (e.x - lastX) * gain + restX
            val dy = (e.y - lastY) * gain + restY
            restX = dx - dx.toInt(); restY = dy - dy.toInt()
            session.pointer(session.pointerX + dx.toInt(), session.pointerY + dy.toInt(), held)
            vp.reveal(session.pointerX.toFloat(), session.pointerY.toFloat())
        } else moveTo(e.x, e.y)
        lastX = e.x; lastY = e.y; lastMove = e.eventTime
    }

    private fun focus(e: MotionEvent, skip: Int) {
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { x += e.getX(i); y += e.getY(i); n++ }
        if (n > 0) { lastX = x / n; lastY = y / n }
    }

    private fun twoFingers(e: MotionEvent) {
        if (e.pointerCount < 2) return // Én finger igjen etter klyping skal ikke klikke eller dra
        val px = lastX; val py = lastY
        focus(e, -1)
        val dx = lastX - px
        val dy = lastY - py
        wheel += dy
        if (!multiMoved && abs(wheel) < slop && !scaler.isInProgress) {
            if (abs(dx) > slop) multiMoved = true
            return
        }
        multiMoved = true
        if (scaler.isInProgress || (vp.zoomed && !trackpad)) {
            vp.pan(dx, dy); wheel = 0f; invalidate()
        } else {
            val step = 24 * density
            while (abs(wheel) >= step) {
                if (!trackpad) moveTo(lastX, lastY)
                session.click(if (wheel > 0) Button.WHEEL_UP else Button.WHEEL_DOWN)
                wheel -= if (wheel > 0) step else -step
            }
        }
    }

    // ---- Ekte mus på nettbrett ----

    private fun mouse(e: MotionEvent): Boolean {
        val s = e.buttonState
        held = when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
            else -> (if (s and MotionEvent.BUTTON_PRIMARY != 0) Button.LEFT else 0) or
                (if (s and MotionEvent.BUTTON_TERTIARY != 0) Button.MIDDLE else 0) or
                (if (s and MotionEvent.BUTTON_SECONDARY != 0) Button.RIGHT else 0)
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        moveTo(e.x, e.y)
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!interactive || !e.isFromSource(InputDevice.SOURCE_MOUSE)) return super.onGenericMotionEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> { held = 0; moveTo(e.x, e.y) }
            MotionEvent.ACTION_SCROLL -> {
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (v != 0f) session.click(if (v > 0) Button.WHEEL_UP else Button.WHEEL_DOWN)
            }
            else -> return super.onGenericMotionEvent(e)
        }
        return true
    }

    // ---- Tastatur ----

    private val pressed = HashMap<Int, Int>()

    private fun releaseKeys() { pressed.values.forEach { session.key(it, false) }; pressed.clear() }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) releaseKeys() // Ellers kan en tast bli hengende på maskinen
    }

    override fun onKeyDown(keyCode: Int, e: KeyEvent): Boolean {
        val sym = if (interactive) keysym(keyCode, e) else 0
        if (sym == 0) return super.onKeyDown(keyCode, e)
        if (session.modifiers.isNotEmpty()) { if (e.repeatCount == 0) session.type(sym); return true }
        pressed[keyCode] = sym
        session.key(sym, true)
        return true
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean {
        val sym = pressed.remove(keyCode) ?: return super.onKeyUp(keyCode, e)
        session.key(sym, false)
        return true
    }

    private fun keysym(code: Int, e: KeyEvent): Int = when (code) {
        KeyEvent.KEYCODE_BACK -> 0
        KeyEvent.KEYCODE_DEL -> Keysym.BACKSPACE
        KeyEvent.KEYCODE_FORWARD_DEL -> Keysym.DELETE
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Keysym.ENTER
        KeyEvent.KEYCODE_TAB -> Keysym.TAB
        KeyEvent.KEYCODE_ESCAPE -> Keysym.ESCAPE
        KeyEvent.KEYCODE_DPAD_LEFT -> Keysym.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Keysym.RIGHT
        KeyEvent.KEYCODE_DPAD_UP -> Keysym.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Keysym.DOWN
        KeyEvent.KEYCODE_MOVE_HOME -> Keysym.HOME
        KeyEvent.KEYCODE_MOVE_END -> Keysym.END
        KeyEvent.KEYCODE_PAGE_UP -> Keysym.PAGE_UP
        KeyEvent.KEYCODE_PAGE_DOWN -> Keysym.PAGE_DOWN
        KeyEvent.KEYCODE_INSERT -> Keysym.INSERT
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> Keysym.SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> Keysym.CTRL
        KeyEvent.KEYCODE_ALT_LEFT -> Keysym.ALT
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> Keysym.SUPER
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> Keysym.f(code - KeyEvent.KEYCODE_F1 + 1)
        else -> {
            // AltGr beholdes, siden den lager tegn som @ og { på norsk tastatur
            var drop = KeyEvent.META_CTRL_MASK or KeyEvent.META_META_MASK
            if (e.metaState and KeyEvent.META_ALT_RIGHT_ON == 0) drop = drop or KeyEvent.META_ALT_MASK
            val c = e.getUnicodeChar(e.metaState and drop.inv())
            // Høyeste bit betyr «død tast» (´, ¨, ^); da sendes selve tegnet
            val ch = c and 0x7FFFFFFF
            if (ch >= 32) Keysym.ofChar(ch) else 0
        }
    }

    fun showKeyboard() {
        requestFocus()
        keyboardTries = 0
        removeCallbacks(openKeyboard)
        post(openKeyboard)
    }

    private var keyboardTries = 0
    /** Android avviser forespørselen til flaten er koblet til tastaturet, så den gjentas kort tid ved behov. */
    private val openKeyboard = object : Runnable {
        override fun run() {
            val ok = inputMethods().isActive(this@RemoteView) && inputMethods().showSoftInput(this@RemoteView, 0)
            if (!ok && keyboardTries++ < 20) postDelayed(this, 50)
        }
    }

    fun hideKeyboard() {
        removeCallbacks(openKeyboard)
        inputMethods().hideSoftInputFromWindow(windowToken, 0)
    }

    private fun inputMethods() = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    override fun onCheckIsTextEditor() = interactive

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        if (!interactive) return null
        // «Synlig passord» slår av ordforslag og autokorrektur, så hvert tegn sendes med en gang
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            private var composing = ""

            /** Noen tastaturer sender ordet på nytt for hver bokstav. Da sendes bare forskjellen. */
            private fun replaceWith(text: String) {
                var same = text.commonPrefixWith(composing).length
                if (same > 0 && Character.isHighSurrogate(text[same - 1])) same--
                repeat(composing.codePointCount(same, composing.length)) { session.type(Keysym.BACKSPACE) }
                session.typeText(text.substring(same))
            }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                replaceWith(text.toString()); composing = ""; return true
            }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                replaceWith(text.toString()); composing = text.toString(); return true
            }
            override fun finishComposingText(): Boolean { composing = ""; return true }
            override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                repeat(before) { session.type(Keysym.BACKSPACE) }
                repeat(after) { session.type(Keysym.DELETE) }
                return true
            }
            override fun performEditorAction(action: Int): Boolean { session.type(Keysym.ENTER); return true }
        }
    }
}
