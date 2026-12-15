package com.notnex.foldhelper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import org.lsposed.hiddenapibypass.HiddenApiBypass
import kotlin.math.abs
import kotlin.math.hypot

/** Курсор поверх картинки рабочего стола. Позиция хранится в координатах дисплея-наложения. */
class DesktopCursor(context: Context) : View(context) {
    var px = 0f
        private set
    var py = 0f
        private set
    private var displayWidth = 1
    private var displayHeight = 1
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        // В единицах пути: холст масштабируется на density
        strokeWidth = 1.2f
    }
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 17f)
        lineTo(4.5f, 13f)
        lineTo(7.5f, 20f)
        lineTo(10f, 19f)
        lineTo(7f, 12f)
        lineTo(13f, 12f)
        close()
    }

    init {
        // Курсор рисуется, но касания пропускает: они идут в SurfaceView под ним
        isClickable = false
        visibility = GONE
    }

    fun setDisplaySize(width: Int, height: Int) {
        displayWidth = maxOf(width, 1)
        displayHeight = maxOf(height, 1)
        px = px.coerceIn(0f, displayWidth - 1f)
        py = py.coerceIn(0f, displayHeight - 1f)
        invalidate()
    }

    fun center() = moveTo(displayWidth / 2f, displayHeight / 2f)

    fun moveBy(dx: Float, dy: Float) = moveTo(px + dx, py + dy)

    private fun moveTo(newX: Float, newY: Float) {
        px = newX.coerceIn(0f, displayWidth - 1f)
        py = newY.coerceIn(0f, displayHeight - 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(px * width / displayWidth, py * height / displayHeight)
        canvas.scale(density, density)
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, stroke)
        canvas.restoreToCount(save)
    }
}

/**
 * Тачпад режима ноутбука: жесты превращаются в события мыши на дисплее-наложении (source MOUSE, displayId ставит служба).
 * Один палец — курсор, тап — левый клик, тап двумя — правый, два пальца — прокрутка,
 * двойной тап с удержанием — перетаскивание.
 */
class DesktopTouchpad(
    context: Context,
    private val cursor: DesktopCursor,
    private val onEvent: (MotionEvent) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val slop = 10 * density
    private val scrollStep = 20 * density
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF232323.toInt() }
    private val body = RectF()

    private var downAt = 0L
    private var maxPointers = 0
    private var moved = false
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var scrollX = 0f
    private var scrollY = 0f
    private var lastTapUp = 0L
    private var dragging = false
    private var pressTime = 0L

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gap = 4 * density
        body.set(gap, gap, w - gap, h - gap)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(body, 12 * density, 12 * density, bodyPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = event.eventTime
                maxPointers = 1
                moved = false
                scrollX = 0f
                scrollY = 0f
                startX = event.x
                startY = event.y
                lastX = event.x
                lastY = event.y
                lastTime = event.eventTime
                // Второе касание вскоре после тапа: удержание превращается в перетаскивание, быстрое отпускание — во второй клик
                if (event.eventTime - lastTapUp < DOUBLE_TAP_MS) {
                    dragging = true
                    press(MotionEvent.BUTTON_PRIMARY)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = maxOf(maxPointers, event.pointerCount)
                resetPosition(event)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Оставшийся палец продолжает с его места: без скачка курсора
                resetPosition(event, skip = event.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP -> up(event)
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) release(MotionEvent.BUTTON_PRIMARY)
                dragging = false
                lastTapUp = 0
            }
        }
        return true
    }

    private fun move(event: MotionEvent) {
        if (event.pointerCount == 1) {
            val dx = event.x - lastX
            val dy = event.y - lastY
            val dt = maxOf(event.eventTime - lastTime, 1L)
            lastX = event.x
            lastY = event.y
            lastTime = event.eventTime
            if (hypot(event.x - startX, event.y - startY) > slop) moved = true
            // Чувствительность ×2, быстрее движение — сильнее ускорение
            val speed = hypot(dx, dy) / dt
            val gain = 2f + minOf(speed, 3f) * 0.5f
            cursor.moveBy(dx * gain, dy * gain)
            send(if (dragging) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE, if (dragging) MotionEvent.BUTTON_PRIMARY else 0)
        } else {
            val cx = centroidX(event)
            val cy = centroidY(event)
            val dx = cx - lastX
            val dy = cy - lastY
            lastX = cx
            lastY = cy
            if (hypot(cx - startX, cy - startY) > slop) moved = true
            scrollX += dx
            scrollY += dy
            val stepsX = (scrollX / scrollStep).toInt()
            val stepsY = (scrollY / scrollStep).toInt()
            if (stepsX != 0 || stepsY != 0) {
                scrollX -= stepsX * scrollStep
                scrollY -= stepsY * scrollStep
                // Как в Windows: палец вниз — страница вниз, то есть VSCROLL отрицательный
                send(MotionEvent.ACTION_SCROLL, 0, vscroll = -stepsY.toFloat(), hscroll = stepsX.toFloat())
            }
        }
    }

    private fun up(event: MotionEvent) {
        val duration = event.eventTime - downAt
        if (dragging) {
            release(MotionEvent.BUTTON_PRIMARY)
            dragging = false
            lastTapUp = 0
            return
        }
        val tap = !moved && abs(duration) < if (maxPointers >= 2) TWO_FINGER_TAP_MS else TAP_MS
        if (tap && maxPointers == 1) {
            click(MotionEvent.BUTTON_PRIMARY)
            lastTapUp = event.eventTime
        } else if (tap && maxPointers == 2) {
            click(MotionEvent.BUTTON_SECONDARY)
            lastTapUp = 0
        } else {
            lastTapUp = 0
        }
    }

    private fun click(button: Int) {
        press(button)
        release(button)
    }

    private fun press(button: Int) {
        pressTime = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, button)
        send(MotionEvent.ACTION_BUTTON_PRESS, button, actionButton = button)
    }

    private fun release(button: Int) {
        send(MotionEvent.ACTION_BUTTON_RELEASE, 0, actionButton = button)
        send(MotionEvent.ACTION_UP, 0)
    }

    private fun resetPosition(event: MotionEvent, skip: Int = -1) {
        var sx = 0f
        var sy = 0f
        var n = 0
        for (i in 0 until event.pointerCount) {
            if (i == skip) continue
            sx += event.getX(i)
            sy += event.getY(i)
            n++
        }
        if (n == 0) return
        lastX = sx / n
        lastY = sy / n
        lastTime = event.eventTime
    }

    private fun centroidX(event: MotionEvent) = (0 until event.pointerCount).sumOf { event.getX(it).toDouble() }.toFloat() / event.pointerCount

    private fun centroidY(event: MotionEvent) = (0 until event.pointerCount).sumOf { event.getY(it).toDouble() }.toFloat() / event.pointerCount

    private fun send(action: Int, buttonState: Int, actionButton: Int = 0, vscroll: Float = 0f, hscroll: Float = 0f) {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = cursor.px
                y = cursor.py
                if (action == MotionEvent.ACTION_SCROLL) {
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
                    setAxisValue(MotionEvent.AXIS_HSCROLL, hscroll)
                }
            },
        )
        val now = SystemClock.uptimeMillis()
        // downTime общий у нажатия, перетаскивания и отпускания; у наведения и прокрутки — текущий
        val downTime = if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_SCROLL) now else pressTime
        val event = MotionEvent.obtain(
            downTime, now, action, 1, props, coords, 0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        if (actionButton != 0) {
            // setActionButton скрыт в SDK
            try {
                HiddenApiBypass.invoke(MotionEvent::class.java, event, "setActionButton", actionButton)
            } catch (e: Throwable) {
                Log.w(TAG, "desktop: setActionButton failed", e)
            }
        }
        onEvent(event)
    }

    private companion object {
        const val TAP_MS = 200L
        const val TWO_FINGER_TAP_MS = 300L
        const val DOUBLE_TAP_MS = 300L
    }
}
