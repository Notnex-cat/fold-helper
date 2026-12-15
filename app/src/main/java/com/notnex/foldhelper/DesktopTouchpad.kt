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

    /** Во сколько пикселей дисплея-наложения уходит один пиксель экрана: наложение меньше экрана при масштабе. */
    var pixelScale = 1f

    fun moveBy(dx: Float, dy: Float) = moveTo(px + dx * pixelScale, py + dy * pixelScale)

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
 * двойной тап с удержанием — перетаскивание. Зажатый на клавиатуре Shift превращает один палец в прокрутку,
 * зажатый Ctrl — в левую кнопку мыши (перетаскивание окон).
 */
class DesktopTouchpad(
    context: Context,
    private val cursor: DesktopCursor,
    private val onEvent: (MotionEvent) -> Unit,
    /** Модификаторы клавиатуры, физически зажатые сейчас (биты HID: Ctrl 0x01, Shift 0x02). */
    private val heldModifiers: () -> Int,
    /** Тачпад использовал эти модификаторы: они не должны залипнуть и уйти в HID. */
    private val useModifiers: (Int) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val slop = 10 * density
    private val scrollStep = 20 * density
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF232323.toInt() }
    private val body = RectF()

    /** Пальцы на тачпаде: по ним идут курсор, клики и прокрутка. */
    private val active = LinkedHashSet<Int>()

    private var downAt = 0L
    private var maxPointers = 0
    private var moved = false

    /** Касание было при зажатом Shift или Ctrl: тап по нему не кликает. */
    private var noClick = false

    /** Левая кнопка нажата зажатым Ctrl и остаётся нажатой, пока Ctrl не отпущен. */
    private var ctrlDrag = false
    private var scrollMode = false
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
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> pointerDown(event, index)
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> pointerUp(event, event.getPointerId(index))
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) release(MotionEvent.BUTTON_PRIMARY)
                dragging = false
                lastTapUp = 0
                active.clear()
                scrollMode = false
            }
        }
        return true
    }

    /** Клавиатура сообщила, что набор зажатых модификаторов изменился: отпущенный Ctrl отпускает кнопку мыши. */
    fun onModifiersChanged() {
        if (ctrlDrag && heldModifiers() and CTRL == 0) {
            ctrlDrag = false
            release(MotionEvent.BUTTON_PRIMARY)
        }
    }

    private fun pointerDown(event: MotionEvent, index: Int) {
        active.add(event.getPointerId(index))
        val modifiers = heldModifiers() and (CTRL or SHIFT)
        if (active.size == 1) {
            downAt = event.eventTime
            maxPointers = 1
            moved = false
            noClick = modifiers != 0
            scrollX = 0f
            scrollY = 0f
            startX = event.getX(index)
            startY = event.getY(index)
            lastX = startX
            lastY = startY
            lastTime = event.eventTime
            // Второе касание вскоре после тапа: удержание превращается в перетаскивание, быстрое отпускание — во второй клик
            if (modifiers == 0 && !ctrlDrag && event.eventTime - lastTapUp < DOUBLE_TAP_MS) {
                dragging = true
                press(MotionEvent.BUTTON_PRIMARY)
            }
        } else {
            maxPointers = maxOf(maxPointers, active.size)
            resetPosition(event)
        }
        // Касание при зажатом модификаторе — его использование: он не должен залипнуть
        if (modifiers != 0) useModifiers(modifiers)
    }

    private fun pointerUp(event: MotionEvent, id: Int) {
        if (!active.remove(id)) return
        if (active.isEmpty()) {
            up(event)
        } else {
            // Оставшийся палец продолжает с его места: без скачка курсора
            resetPosition(event)
        }
    }

    private fun move(event: MotionEvent) {
        val indexes = active.map { event.findPointerIndex(it) }.filter { it >= 0 }
        if (indexes.isEmpty()) return
        val modifiers = heldModifiers()
        val shift = modifiers and SHIFT != 0
        if (shift) {
            noClick = true
            useModifiers(SHIFT)
        }
        // Два пальца или один при зажатом Shift: прокрутка по обеим осям
        val scrolling = indexes.size >= 2 || shift
        if (scrolling != scrollMode) {
            // Режим сменился посреди касания: новая точка отсчёта, без скачка
            scrollMode = scrolling
            resetPosition(event)
            return
        }
        if (!scrolling) {
            val i = indexes[0]
            if (modifiers and CTRL != 0 && !ctrlDrag) {
                // Первое движение при зажатом Ctrl: левая кнопка нажимается в позиции курсора и остаётся до отпускания Ctrl
                ctrlDrag = true
                noClick = true
                useModifiers(CTRL)
                press(MotionEvent.BUTTON_PRIMARY)
            }
            val dx = event.getX(i) - lastX
            val dy = event.getY(i) - lastY
            val dt = maxOf(event.eventTime - lastTime, 1L)
            lastX = event.getX(i)
            lastY = event.getY(i)
            lastTime = event.eventTime
            if (hypot(lastX - startX, lastY - startY) > slop) moved = true
            // Чувствительность ×2, быстрее движение — сильнее ускорение
            val speed = hypot(dx, dy) / dt
            val gain = 2f + minOf(speed, 3f) * 0.5f
            cursor.moveBy(dx * gain, dy * gain)
            val pressed = dragging || ctrlDrag
            send(if (pressed) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE, if (pressed) MotionEvent.BUTTON_PRIMARY else 0)
        } else {
            val cx = indexes.sumOf { event.getX(it).toDouble() }.toFloat() / indexes.size
            val cy = indexes.sumOf { event.getY(it).toDouble() }.toFloat() / indexes.size
            val dx = cx - lastX
            val dy = cy - lastY
            lastX = cx
            lastY = cy
            if (hypot(cx - startX, cy - startY) > slop) moved = true
            scroll(dx, dy)
        }
    }

    private fun scroll(dx: Float, dy: Float) {
        scrollX += dx
        scrollY += dy
        val stepsX = (scrollX / scrollStep).toInt()
        val stepsY = (scrollY / scrollStep).toInt()
        if (stepsX == 0 && stepsY == 0) return
        scrollX -= stepsX * scrollStep
        scrollY -= stepsY * scrollStep
        // Направление подобрано на устройстве: палец вниз — VSCROLL положительный
        send(MotionEvent.ACTION_SCROLL, 0, vscroll = stepsY.toFloat(), hscroll = -stepsX.toFloat())
    }

    private fun up(event: MotionEvent) {
        val duration = event.eventTime - downAt
        scrollMode = false
        if (ctrlDrag) {
            // Кнопка остаётся нажатой: палец можно поставить снова
            lastTapUp = 0
            return
        }
        if (dragging) {
            release(MotionEvent.BUTTON_PRIMARY)
            dragging = false
            lastTapUp = 0
            return
        }
        val tap = !noClick && !moved && abs(duration) < if (maxPointers >= 2) TWO_FINGER_TAP_MS else TAP_MS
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

    /** Точка отсчёта движения — середина пальцев (после смены их набора курсор не прыгает). */
    private fun resetPosition(event: MotionEvent) {
        val indexes = active.map { event.findPointerIndex(it) }.filter { it >= 0 }
        if (indexes.isEmpty()) return
        lastX = indexes.sumOf { event.getX(it).toDouble() }.toFloat() / indexes.size
        lastY = indexes.sumOf { event.getY(it).toDouble() }.toFloat() / indexes.size
        lastTime = event.eventTime
    }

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
        const val CTRL = 0x01
        const val SHIFT = 0x02
        const val TAP_MS = 200L
        const val TWO_FINGER_TAP_MS = 300L
        const val DOUBLE_TAP_MS = 300L
    }
}
