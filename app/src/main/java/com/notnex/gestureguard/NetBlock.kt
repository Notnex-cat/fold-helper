package com.notnex.gestureguard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Полностью отключает приложениям интернет: Wi-Fi, мобильные данные, VPN — всё. Работает через
 * системный файрвол (цепочка OEM_DENY_3, `cmd connectivity`). Менять его может только shell,
 * поэтому нужен Shizuku на любом targetSdk. Система забывает правила после перезагрузки:
 * [restore] возвращает их один раз за загрузку, как только появится Shizuku.
 */
object NetBlock {
    class App(val packageName: String, val label: String)

    fun blocked(context: Context): Set<String> =
        prefs(context).getStringSet(Key.NET_BLOCKED, null)?.toSet() ?: emptySet()

    /** Блокирует поток. Возвращает текст ошибки или null. */
    @Synchronized
    fun set(context: Context, packageName: String, block: Boolean): String? {
        val now = blocked(context).let { if (block) it + packageName else it - packageName }
        return try {
            Shell.use(context) { shell -> apply(shell, now, unblocked = packageName.takeUnless { block }) }
            prefs(context).edit()
                .putStringSet(Key.NET_BLOCKED, now)
                .putInt(Key.NET_BOOT, bootCount(context))
                .apply()
            null
        } catch (e: ShellUnavailable) {
            e.message
        } catch (e: Exception) {
            Log.e(TAG, "net block $packageName", e)
            "Ошибка: ${e.message}"
        }
    }

    /** Блокирует поток. После перезагрузки правила пусты: вернуть их, если в этой загрузке ещё не возвращали. */
    @Synchronized
    fun restore(context: Context) {
        val list = blocked(context)
        val boot = bootCount(context)
        if (list.isEmpty() || prefs(context).getInt(Key.NET_BOOT, -1) == boot) return
        try {
            Shell.use(context) { shell -> apply(shell, list, unblocked = null) }
            prefs(context).edit().putInt(Key.NET_BOOT, boot).apply()
            Log.i(TAG, "net block restored: ${list.size}")
        } catch (e: Exception) {
            Log.e(TAG, "net block restore", e)
        }
    }

    /** Весь список сразу: так первая же правка после перезагрузки возвращает и остальные правила. */
    private fun apply(shell: IShellService, list: Set<String>, unblocked: String?) {
        if (list.isNotEmpty()) check(shell.setNetworkChain(true) == 0) { "файрвол не включился" }
        for (name in list) check(shell.setNetworking(name, false) == 0) { "не удалось закрыть $name" }
        if (unblocked != null) check(shell.setNetworking(unblocked, true) == 0) { "не удалось открыть $unblocked" }
        // Пустая цепочка ничего не делает, но выключенной её оставляет и сама система
        if (list.isEmpty()) shell.setNetworkChain(false)
    }

    /** Приложения с иконкой на рабочем столе и доступом в интернет, плюс уже закрытые. Блокирует поток. */
    fun apps(context: Context): List<App> {
        val pm = context.packageManager
        val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }
            .toSet()
        val blocked = blocked(context)
        return (launchable + blocked)
            .filter { it != context.packageName }
            .filter { it in blocked || pm.checkPermission(Manifest.permission.INTERNET, it) == PackageManager.PERMISSION_GRANTED }
            .mapNotNull { name ->
                try {
                    App(name, pm.getApplicationInfo(name, 0).loadLabel(pm).toString())
                } catch (e: PackageManager.NameNotFoundException) {
                    null
                }
            }
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}
