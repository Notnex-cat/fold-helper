package com.notnex.foldhelper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

/**
 * Экранная клавиатура режима ноутбука: ПК-раскладка ЙЦУКЕН, клавиши шлют HID usage по физическому положению,
 * раскладку переводит сама система. Отчёты уходят в [onReport] (8 байт boot-клавиатуры), 🌐 вызывает [onGlobe].
 */
class DesktopKeyboard(
    context: Context,
    private val onReport: (ByteArray) -> Unit,
    private val onGlobe: () -> Unit,
    /** Набор физически зажатых модификаторов изменился (тачпад следит за Shift и Ctrl). */
    private val onModifiersChanged: () -> Unit = {},
) : View(context) {

    private class Key(
        /** Подпись в русской раскладке (у клавиш без пары — единственная). */
        val ru: String,
        /** Подпись в английской раскладке; null — клавиша от языка не зависит. */
        val en: String?,
        val usage: Int,
        val weight: Float,
        /** Бит модификатора для Shift/Ctrl/Alt, иначе 0. */
        val modifier: Int = 0,
        /** 🌐: переключение языка, в систему не шлётся. */
        val globe: Boolean = false,
    ) {
        val rect = RectF()

        /** Крупная подпись и мелкая в углу: меняются местами вместе с языком. */
        var label = ru
        var corner = en

        fun showLanguage(russian: Boolean) {
            if (en == null) return
            label = if (russian) ru else en
            corner = if (russian) en else ru
        }
        val repeats get() = modifier == 0 && !globe && usage != CAPS
    }

    private val rows: List<List<Key>> = listOf(
        listOf(Key("Ё", "`", 0x35, 1f)) + "1234567890".map { Key("$it", null, if (it == '0') 0x27 else 0x1E + (it - '1'), 1f) } +
            listOf(Key("-", null, 0x2D, 1f), Key("=", null, 0x2E, 1f), Key("⌫", null, 0x2A, 2f)),
        listOf(Key("Tab", null, 0x2B, 1.5f)) + letters("ЙЦУКЕНГШЩЗХЪ", "QWERTYUIOP[]", intArrayOf(0x14, 0x1A, 0x08, 0x15, 0x17, 0x1C, 0x18, 0x0C, 0x12, 0x13, 0x2F, 0x30)) +
            listOf(Key("\\", null, 0x31, 1.5f)),
        listOf(Key("Caps", null, CAPS, 1.75f)) + letters("ФЫВАПРОЛДЖЭ", "ASDFGHJKL;'", intArrayOf(0x04, 0x16, 0x07, 0x09, 0x0A, 0x0B, 0x0D, 0x0E, 0x0F, 0x33, 0x34)) +
            listOf(Key("Enter", null, 0x28, 2.25f)),
        listOf(Key("Shift", null, 0, 2.25f, MOD_SHIFT)) + letters("ЯЧСМИТЬБЮ.", "ZXCVBNM,./", intArrayOf(0x1D, 0x1B, 0x06, 0x19, 0x05, 0x11, 0x10, 0x36, 0x37, 0x38)) +
            listOf(Key("Shift", null, 0, 2.75f, MOD_SHIFT)),
        listOf(
            Key("Ctrl", null, 0, 1.5f, MOD_CTRL), Key("Alt", null, 0, 1.5f, MOD_ALT), Key("🌐", null, 0, 1.5f, globe = true),
            Key("", null, 0x2C, 6.5f), Key("←", null, 0x50, 1f), Key("↑", null, 0x52, 1f), Key("↓", null, 0x51, 1f), Key("→", null, 0x4F, 1f),
        ),
    )

    private val density = resources.displayMetrics.density
    private val gap = 4 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2B2B2B.toInt() }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val latinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9A9A.toInt(); textSize = sp(10f) }
    private val handler = Handler(Looper.getMainLooper())

    /** Нажатые пальцами клавиши по номеру пальца. */
    private val held = LinkedHashMap<Int, Key>()

    /** Модификаторы, лежащие под пальцами прямо сейчас, по номеру пальца. */
    private val modTouches = LinkedHashMap<Int, Key>()

    /** Залипший бит этого модификатора до нажатия: к нему возвращаемся, если тачпад использовал зажатый модификатор. */
    private val stickyBefore = HashMap<Int, Int>()

    /** Залипшие модификаторы: держатся до следующей обычной клавиши. */
    private var sticky = 0

    /** Модификаторы, с которыми нажаты сейчас удерживаемые клавиши. */
    private var holdMods = 0
    private var repeatKey: Key? = null

    private val repeat = object : Runnable {
        override fun run() {
            val key = repeatKey ?: return
            // Отпустить и нажать снова: система повторяет только новое нажатие
            send(holdMods, heldCodes() - key.usage)
            send(holdMods, heldCodes())
            handler.postDelayed(this, REPEAT_INTERVAL_MS)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val rowHeight = (h - gap * (rows.size + 1)) / rows.size
        rows.forEachIndexed { index, row ->
            val total = row.sumOf { it.weight.toDouble() }.toFloat()
            val unit = (w - gap * (row.size + 1)) / total
            var x = gap
            val top = gap + index * (rowHeight + gap)
            for (key in row) {
                key.rect.set(x, top, x + unit * key.weight, top + rowHeight)
                x = key.rect.right + gap
            }
        }
        labelPaint.textSize = minOf(rowHeight * 0.4f, sp(22f))
    }

    override fun onDraw(canvas: Canvas) {
        val radius = 8 * density
        for (row in rows) for (key in row) {
            val pressed = held.containsValue(key) || modTouches.containsValue(key) || (key.modifier != 0 && sticky and key.modifier != 0)
            fill.color = if (pressed) 0xFF5A5A5A.toInt() else 0xFF2B2B2B.toInt()
            canvas.drawRoundRect(key.rect, radius, radius, fill)
            val baseline = key.rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2
            canvas.drawText(key.label, key.rect.centerX(), baseline, labelPaint)
            key.corner?.let { canvas.drawText(it, key.rect.right - latinPaint.measureText(it) - 4 * density, key.rect.top + latinPaint.textSize + 2 * density, latinPaint) }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                keyAt(event.getX(index), event.getY(index))?.let { press(event.getPointerId(index), it) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event.getPointerId(event.actionIndex))
            MotionEvent.ACTION_CANCEL -> (held.keys + modTouches.keys).toList().forEach(::release)
        }
        return true
    }

    /**
     * Биты HID-модификаторов, зажатых пальцем сейчас, для жестов тачпада. Настройка читается при каждом обращении:
     * её переключают в приложении во время сессии. Выключена — 0, и модификаторы ведут себя как обычные залипающие клавиши.
     */
    val physicalModifiers: Int
        get() = if (prefs(context).getBoolean(com.notnex.foldhelper.Key.DESKTOP_MODIFIER_GESTURES, true)) {
            modTouches.values.fold(0) { bits, key -> bits or key.modifier }
        } else {
            0
        }

    /**
     * Тачпад использовал зажатый модификатор (Shift — прокрутка, Ctrl — кнопка мыши): он не должен залипнуть
     * и уйти в HID, поэтому залипание возвращается к состоянию до нажатия.
     */
    fun consumeModifiers(mask: Int) {
        for ((pointer, key) in modTouches) {
            if (key.modifier and mask == 0) continue
            val restored = (sticky and key.modifier.inv()) or (stickyBefore[pointer] ?: 0)
            if (restored != sticky) {
                sticky = restored
                invalidate()
            }
        }
    }

    private fun keyAt(x: Float, y: Float): Key? {
        for (row in rows) for (key in row) if (key.rect.contains(x, y)) return key
        return null
    }

    private fun press(pointer: Int, key: Key) {
        if (key.globe) {
            onGlobe()
            return
        }
        if (key.modifier != 0) {
            // В HID модификатор не уходит сразу: он применится к следующей клавише, а тачпад может его перехватить
            modTouches[pointer] = key
            stickyBefore[pointer] = sticky and key.modifier
            sticky = sticky xor key.modifier
            invalidate()
            onModifiersChanged()
            return
        }
        if (held.isEmpty()) {
            holdMods = sticky
            sticky = 0
        }
        held[pointer] = key
        send(holdMods, heldCodes())
        invalidate()
        if (APP_REPEAT && key.repeats) {
            handler.removeCallbacks(repeat)
            repeatKey = key
            handler.postDelayed(repeat, REPEAT_DELAY_MS)
        }
    }

    private fun release(pointer: Int) {
        if (modTouches.remove(pointer) != null) {
            stickyBefore.remove(pointer)
            invalidate()
            onModifiersChanged()
            return
        }
        val key = held.remove(pointer) ?: return
        if (repeatKey === key) {
            repeatKey = null
            handler.removeCallbacks(repeat)
        }
        if (held.isEmpty()) holdMods = 0
        send(holdMods or sticky, heldCodes())
        invalidate()
    }

    /** Коды удерживаемых клавиш, не больше шести (лишние boot-отчёт не вмещает). */
    private fun heldCodes(): List<Int> = held.values.map { it.usage }.take(6)

    private fun send(modifiers: Int, codes: List<Int>) {
        val report = ByteArray(8)
        report[0] = modifiers.toByte()
        codes.forEachIndexed { i, code -> report[2 + i] = code.toByte() }
        onReport(report)
    }

    /** Язык: подпись клавиши 🌐 (код языка) и подписи букв — крупно язык раскладки, в углу второй. Не «RU» считается английским. */
    fun setLanguage(label: String) {
        // На 🌐 всегда значок: язык видно по подписям букв
        rows.flatten().forEach { if (!it.globe) it.showLanguage(label == "RU") }
        invalidate()
    }

    /** Снимает всё нажатое и залипшее: при выходе из режима система не должна остаться с зажатой клавишей. */
    fun reset() {
        handler.removeCallbacks(repeat)
        repeatKey = null
        held.clear()
        sticky = 0
        holdMods = 0
        modTouches.clear()
        stickyBefore.clear()
        onModifiersChanged()
        onReport(ByteArray(8))
        invalidate()
    }

    private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private companion object {
        const val MOD_CTRL = 0x01
        const val MOD_SHIFT = 0x02
        const val MOD_ALT = 0x04
        const val CAPS = 0x39
        const val REPEAT_DELAY_MS = 500L
        const val REPEAT_INTERVAL_MS = 50L

        /** Повтор делает само приложение; false — оставить повтор системе (InputDispatcher повторяет удерживаемую клавишу сам). */
        const val APP_REPEAT = true

        fun letters(labels: String, latin: String, usages: IntArray): List<Key> =
            labels.indices.map { Key(labels[it].toString(), latin[it].toString(), usages[it], 1f) }
    }
}
