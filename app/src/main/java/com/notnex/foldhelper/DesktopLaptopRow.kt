package com.notnex.foldhelper

import android.content.Context
import android.view.MotionEvent
import android.widget.LinearLayout

/** Нижняя половина экрана в режиме ноутбука: клавиатура слева (70 %) и тачпад справа (30 %). */
class DesktopLaptopRow(
    context: Context,
    cursor: DesktopCursor,
    onReport: (ByteArray) -> Unit,
    onMotion: (MotionEvent) -> Unit,
) : LinearLayout(context) {
    val keyboard = DesktopKeyboard(context, onReport)
    private val touchpad = DesktopTouchpad(context, cursor, onMotion)

    init {
        orientation = HORIZONTAL
        addView(keyboard, LayoutParams(0, LayoutParams.MATCH_PARENT, 0.7f))
        addView(touchpad, LayoutParams(0, LayoutParams.MATCH_PARENT, 0.3f))
    }
}
