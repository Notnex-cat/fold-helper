package com.notnex.gestureguard

import android.os.Process
import android.util.Log
import android.view.Display
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * То же, что `wm density`, но из приложения: IWindowManager проверяет только WRITE_SECURE_SETTINGS.
 * Меняется всегда тот экран, который сейчас включён.
 */
object Density {
    private val windowManager: Any by lazy {
        val exempted = HiddenApiBypass.addHiddenApiExemptions("Landroid/view/IWindowManager", "Landroid/view/WindowManagerGlobal")
        Log.i(TAG, "hidden api exemption: $exempted")
        Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
    }

    private val userId: Int get() = Process.myUid() / 100_000

    fun current(): Int = call("getBaseDisplayDensity", Display.DEFAULT_DISPLAY) as Int

    fun set(dpi: Int) {
        call("setForcedDisplayDensityForUser", Display.DEFAULT_DISPLAY, dpi, userId)
    }

    fun reset() {
        call("clearForcedDisplayDensityForUser", Display.DEFAULT_DISPLAY, userId)
    }

    private fun call(name: String, vararg args: Int): Any? {
        // Обращение к windowManager идёт первым: оно же снимает запрет на поиск скрытых методов
        val target = windowManager
        val types = Array<Class<*>>(args.size) { Int::class.javaPrimitiveType!! }
        val method = Class.forName("android.view.IWindowManager").getMethod(name, *types)
        return method.invoke(target, *args.toTypedArray())
    }
}
