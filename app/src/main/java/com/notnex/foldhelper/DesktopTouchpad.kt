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
 * Тачпад режима ноутбука: рисует поверхность, жесты разбирает [TouchpadGestures].
 */
class DesktopTouchpad(
    context: Context,
    cursor: DesktopCursor,
    onEvent: (MotionEvent) -> Unit,
    /** Модификаторы клавиатуры, физически зажатые сейчас (биты HID: Ctrl 0x01, Shift 0x02). */
    heldModifiers: () -> Int,
    /** Тачпад использовал эти модификаторы: они не должны залипнуть и уйти в HID. */
    useModifiers: (Int) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF232323.toInt() }
    private val body = RectF()
    private val gestures = TouchpadGestures(density, cursor, onEvent, heldModifiers, useModifiers)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gap = 4 * density
        body.set(gap, gap, w - gap, h - gap)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(body, 12 * density, 12 * density, bodyPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouch(event)

    /** Клавиатура сообщила, что набор зажатых модификаторов изменился. */
    fun onModifiersChanged() = gestures.onModifiersChanged()
}
