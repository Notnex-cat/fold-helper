package com.notnex.gestureguard

import kotlin.system.exitProcess

/** Работает в процессе Shizuku с правами shell. Умеет ровно три команды. */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun allowAllLinks(packageName: String, userId: Int): Int =
        ProcessBuilder(
            "pm", "set-app-links-user-selection",
            "--user", userId.toString(), "--package", packageName, "true", "all"
        ).redirectErrorStream(true).start().let { process ->
            process.inputStream.readBytes()
            process.waitFor()
        }

    override fun batteryDump(): String =
        ProcessBuilder("dumpsys", "battery").start().let { process ->
            val dump = process.inputStream.bufferedReader().readText()
            process.waitFor()
            dump
        }

    // Закрытую системную настройку приложению менять нельзя, а shell можно
    override fun setBatteryBackground(shown: Boolean): Int =
        ProcessBuilder(
            "settings", "put", "system", "show_battery_background", if (shown) "1" else "0"
        ).redirectErrorStream(true).start().let { process ->
            process.inputStream.readBytes()
            process.waitFor()
        }
}
