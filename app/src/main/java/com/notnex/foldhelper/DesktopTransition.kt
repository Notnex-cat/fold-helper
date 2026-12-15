package com.notnex.foldhelper

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Плавный переход режима ноутбука. Дисплей-наложение меняет режим с паузой (картинка чернеет и проявляется заново),
 * поэтому перед сменой снимается кадр SurfaceView и висит поверх картинки, пока режим не сменится.
 * Клавиатура выезжает снизу при сгибе и уезжает вниз при разгибе. Всё только визуально: состояние ввода меняет Desktop.
 */
class DesktopTransition(
    private val context: Context,
    /** Корневой вид окна: снимок лежит в нём над [area] и под [row], чтобы клавиатура его закрывала. */
    private val frame: FrameLayout,
    private val area: FrameLayout,
    private val surfaceView: SurfaceView,
    private val row: View,
    private val rowHeight: Int,
    /** Переход закончился: вернуть курсор. */
    private val onIdle: () -> Unit,
) {
    /** Идёт переход (снимок на экране): курсор скрыт, ряд клавиатуры двигает переход. */
    var active = false
        private set

    // Отдельный Handler: общий в Desktop чистится при каждом событии шарнира
    private val timer = Handler(Looper.getMainLooper())
    private var freeze: ImageView? = null
    private var bitmap: Bitmap? = null

    /** Сгиб (true) или разгиб (false) — куда идёт переход сейчас. */
    private var target = false
    private var copying = false
    private val finishRunnable = Runnable { finish() }

    /**
     * Начинает переход и вызывает [request] (запрос нового режима дисплея) после снимка кадра.
     * Если снимок не получился, [request] вызывается сразу и анимации нет.
     */
    fun begin(on: Boolean, request: () -> Unit) {
        if (freeze != null) {
            // Переключили повторно: снимок остаётся, переход идёт от текущего состояния
            restart(on)
            request()
            return
        }
        val width = surfaceView.width
        val height = surfaceView.height
        if (copying || width <= 0 || height <= 0 || !surfaceView.holder.surface.isValid) {
            request()
            return
        }
        copying = true
        val copy = Bitmap.createBitmap(maxOf(width / 2, 1), maxOf(height / 2, 1), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(surfaceView, copy, { result ->
                copying = false
                if (result == PixelCopy.SUCCESS) {
                    show(copy, width, height, on)
                } else {
                    Log.w(TAG, "desktop: snapshot failed, code=$result")
                    copy.recycle()
                }
                request()
            }, timer)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: snapshot failed", e)
            copying = false
            copy.recycle()
            request()
        }
    }

    /** Размер дисплея-наложения сменился: через SETTLE_MS после последней смены снимок гаснет. */
    fun overlayResized() {
        if (freeze == null) return
        timer.removeCallbacks(finishRunnable)
        timer.postDelayed(finishRunnable, SETTLE_MS)
    }

    /** Всё убрать сразу (конец сессии). */
    fun cancel() {
        timer.removeCallbacksAndMessages(null)
        row.animate().cancel()
        freeze?.animate()?.cancel()
        removeFreeze()
        row.translationY = 0f
    }

    private fun show(copy: Bitmap, width: Int, height: Int, on: Boolean) {
        val view = ImageView(context).apply {
            setImageBitmap(copy)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        bitmap = copy
        freeze = view
        // Размер фиксирован на момент снимка; сразу над картинкой (индекс 0 в area), под курсором, ручкой и панелью
        area.addView(view, 1, FrameLayout.LayoutParams(width, height, Gravity.TOP))
        active = true
        target = on
        startRow(on)
        timer.postDelayed(finishRunnable, FALLBACK_MS)
    }

    private fun restart(on: Boolean) {
        timer.removeCallbacks(finishRunnable)
        freeze?.animate()?.cancel()
        freeze?.alpha = 1f
        target = on
        startRow(on)
        timer.postDelayed(finishRunnable, FALLBACK_MS)
    }

    /** Сгиб: клавиатура выезжает снизу; при разгибе она остаётся на месте до исчезновения снимка. */
    private fun startRow(on: Boolean) {
        row.animate().cancel()
        if (!on) return
        if (row.visibility != View.VISIBLE) {
            row.translationY = rowHeight.toFloat()
            row.visibility = View.VISIBLE
        }
        row.animate().translationY(0f).setDuration(SLIDE_IN_MS).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun finish() {
        timer.removeCallbacks(finishRunnable)
        val view = freeze ?: return
        view.animate().alpha(0f).setDuration(FADE_MS).withEndAction { removeFreeze(); onIdle() }.start()
        if (!target) {
            row.animate().translationY(rowHeight.toFloat()).setDuration(SLIDE_OUT_MS).setInterpolator(AccelerateInterpolator())
                .withEndAction {
                    // Если за это время началась новая сгибающая смена, ряд остаётся
                    if (!target) {
                        row.visibility = View.GONE
                        row.translationY = 0f
                    }
                }.start()
        }
    }

    private fun removeFreeze() {
        freeze?.let { area.removeView(it) }
        freeze = null
        bitmap?.recycle()
        bitmap = null
        active = false
    }

    companion object {
        const val SETTLE_MS = 300L
        private const val FALLBACK_MS = 1500L
        private const val SLIDE_IN_MS = 250L
        private const val FADE_MS = 120L
        private const val SLIDE_OUT_MS = 220L
    }
}
