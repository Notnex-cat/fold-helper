package com.notnex.foldhelper

import android.content.Context
import android.view.MotionEvent
import android.widget.LinearLayout

/**
 * Нижняя половина экрана в режиме ноутбука: клавиатура слева (70 %) и тачпад справа (30 %).
 * Связь между ними: зажатые на клавиатуре Shift и Ctrl меняют поведение тачпада.
 */
class DesktopLaptopRow(
    context: Context,
    cursor: DesktopCursor,
    onReport: (ByteArray) -> Unit,
    onGlobe: () -> Unit,
    onMotion: (MotionEvent) -> Unit,
) : LinearLayout(context) {
    val keyboard: DesktopKeyboard = DesktopKeyboard(context, onReport, onGlobe, onModifiersChanged = { touchpad.onModifiersChanged() })
    private val touchpad: DesktopTouchpad = DesktopTouchpad(
        context, cursor, onMotion,
        heldModifiers = { keyboard.physicalModifiers },
        useModifiers = keyboard::consumeModifiers,
    )

    init {
        orientation = HORIZONTAL
        // Пальцы на клавиатуре и на тачпаде одновременно: каждый вид получает только свои касания
        isMotionEventSplittingEnabled = true
        addView(keyboard, LayoutParams(0, LayoutParams.MATCH_PARENT, 0.7f))
        addView(touchpad, LayoutParams(0, LayoutParams.MATCH_PARENT, 0.3f))
    }
}
