package com.notnex.foldhelper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Отключение приложений, как `pm disable-user` с компьютера: приложение не запускается и пропадает
 * с рабочего стола, но остаётся в системе вместе с данными. Чужие приложения включать и выключать
 * может только система или shell, поэтому нужен Shizuku.
 */
object AppDisable {
    /**
     * Без этого телефон не загрузится или его уже не вернуть: ядро, оболочка, настройки, телефония,
     * shell (на нём работают adb и Shizuku), Shizuku и сам Fold Helper.
     */
    private val CRITICAL = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.android.providers.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "moe.shizuku.privileged.api",
    )

    /** Все приложения, кроме тех, что отключать нельзя. */
    suspend fun apps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val keep = CRITICAL + context.packageName + listOfNotNull(launcher(context), keyboard(context))
        pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { it.packageName !in keep }
            .map { AppList.entry(pm, it) }
    }

    /** Отключённые пользователем или системой. */
    suspend fun disabled(context: Context): Set<String> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        // Точное состояние спрашиваем только у тех, у кого флаг enabled уже сброшен
        pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { !it.enabled }
            .filterTo(mutableSetOf()) { isDisabled(pm, it.packageName) }
            .mapTo(mutableSetOf()) { it.packageName }
    }

    /**
     * Отключить сразу многие, одним подключением к Shizuku (восстановление из файла). Неустановленные
     * пропускаются. Возвращает отключённые, включая уже отключённые раньше. Бросает ShellUnavailable.
     */
    suspend fun disableAll(context: Context, names: Set<String>): Set<String> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val installed = names.filterTo(mutableSetOf()) { it !in CRITICAL && it != context.packageName && isInstalled(pm, it) }
        val targets = installed.filterNot { isDisabled(pm, it) }
        if (targets.isNotEmpty()) {
            val userId = Process.myUid() / 100_000
            Shell.use(context) { shell -> targets.forEach { shell.setAppEnabled(it, false, userId) } }
        }
        installed.filterTo(mutableSetOf()) { isDisabled(pm, it) }
    }

    private fun isInstalled(pm: PackageManager, packageName: String): Boolean = try {
        pm.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Возвращает текст ошибки или null. */
    suspend fun set(context: Context, packageName: String, disable: Boolean): String? = withContext(Dispatchers.IO) {
        if (packageName in CRITICAL) return@withContext context.getString(R.string.app_critical)
        try {
            val code = Shell.use(context) { it.setAppEnabled(packageName, !disable, Process.myUid() / 100_000) }
            when {
                isDisabled(context.packageManager, packageName) == disable -> null
                else -> context.getString(R.string.app_not_changed, code)
            }
        } catch (e: ShellUnavailable) {
            e.message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "app disable $packageName", e)
            context.getString(R.string.error, e.message)
        }
    }

    private fun isDisabled(pm: PackageManager, packageName: String): Boolean = try {
        pm.getApplicationEnabledSetting(packageName) in setOf(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        )
    } catch (e: IllegalArgumentException) {
        false
    }

    private fun launcher(context: Context): String? =
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName

    private fun keyboard(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
}
