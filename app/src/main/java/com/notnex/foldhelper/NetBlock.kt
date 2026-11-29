package com.notnex.foldhelper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Полностью отключает приложениям интернет: Wi-Fi, мобильные данные, через VPN тоже. Два слоя, оба через Shizuku:
 * - цепочка файрвола OEM_DENY_3 (`cmd connectivity`) закрывает сеть сразу, но живёт до перезагрузки;
 * - правила Samsung «Wi-Fi» и «мобильные данные» система хранит сама и при загрузке применяет
 *   от своего имени, поэтому запрет действует с первой секунды после перезагрузки, без Shizuku.
 * Обратная сторона: применённое при загрузке правило Samsung снять может только система, тоже при
 * загрузке. Приложению, закрытому до последней перезагрузки, интернет вернётся после следующей.
 */
object NetBlock {
    /** sync, set и blockAll правят один и тот же список: по одному за раз. */
    private val mutex = Mutex()

    fun blocked(context: Context): Set<String> =
        prefs(context).getStringSet(Key.NET_BLOCKED, null)?.toSet() ?: emptySet()

    /** Открытые, но ещё без сети до перезагрузки. После перезагрузки список пуст. */
    fun waitingReboot(context: Context): Set<String> {
        val prefs = prefs(context)
        if (prefs.getInt(Key.NET_PENDING_BOOT, -1) != bootCount(context)) return emptySet()
        return prefs.getStringSet(Key.NET_PENDING, null)?.toSet() ?: emptySet()
    }

    /**
     * Сверяет список с правилами Samsung в системе. Они переживают удаление и переустановку Fold Helper,
     * а настройки приложения — нет: без сверки закрытое приложение выглядело бы открытым.
     * Список запретов мобильных данных система отдаёт без особых прав, Shizuku не нужен; Fold Helper
     * всегда ставит оба правила сразу, так что этого списка хватает.
     * Возвращает true, если список изменился.
     */
    suspend fun sync(context: Context): Boolean = withContext(Dispatchers.IO) { mutex.withLock { syncLocked(context) } }

    private fun syncLocked(context: Context): Boolean {
        val uids = systemBlockedUids() ?: return false
        val pm = context.packageManager
        // Только uid одного пакета: общие uid (например, службы Google, которым Samsung сам временно
        // режет сеть ради батареи) в список не попадают
        val fromSystem = uids.filter { it >= Process.FIRST_APPLICATION_UID }
            .mapNotNull { uid -> pm.getPackagesForUid(uid)?.singleOrNull() }
            .toSet()
        val known = blocked(context)
        val added = fromSystem - known
        // Снято не нами или приложение удалено
        val removed = known.filterTo(mutableSetOf()) { uidOf(context, it) !in uids }
        if (added.isEmpty() && removed.isEmpty()) return false

        val boot = bootCount(context)
        prefs(context).edit().apply {
            putStringSet(Key.NET_BLOCKED, known + added - removed)
            // Найденное правило старше этой загрузки: оно уже в ядре, снимется только перезагрузкой
            added.forEach { putInt(Key.NET_SINCE_PREFIX + it, boot - 1) }
            removed.forEach { remove(Key.NET_SINCE_PREFIX + it) }
        }.apply()
        Log.i(TAG, "net block sync: +$added -$removed")
        return true
    }

    private fun systemBlockedUids(): Set<Int>? = try {
        HiddenApiBypass.addHiddenApiExemptions("Landroid/net/INetworkPolicyManager", "Landroid/os/ServiceManager")
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "netpolicy") as IBinder
        val policy = Class.forName("android.net.INetworkPolicyManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        (policy.javaClass.getMethod("getAllFirewallRuleMobileData").invoke(policy) as IntArray).toSet()
    } catch (e: Exception) {
        Log.e(TAG, "net block: system rules unreadable", e)
        null
    }

    /** Возвращает текст для пользователя или null, если сказать нечего. */
    suspend fun set(context: Context, packageName: String, block: Boolean): String? =
        withContext(Dispatchers.IO) { mutex.withLock { setLocked(context, packageName, block) } }

    private suspend fun setLocked(context: Context, packageName: String, block: Boolean): String? {
        val uid = uidOf(context, packageName) ?: return context.getString(R.string.app_not_installed)
        val boot = bootCount(context)
        val prefs = prefs(context)
        // Удалённые выпадают: их правила система стирает сама вместе с uid
        val now = blocked(context).filterTo(mutableSetOf()) { uidOf(context, it) != null }
            .also { if (block) it += packageName else it -= packageName }
        try {
            Shell.use(context) { shell ->
                if (block) check(shell.setNetworkChain(true) == 0) { context.getString(R.string.firewall_off) }
                check(shell.setNetworking(packageName, !block) == 0) { context.getString(R.string.firewall_rejected) }
                check(shell.setPersistentRule(uid, !block)) { context.getString(R.string.rule_not_saved) }
                // Пустая цепочка ничего не делает; выключенной её держит и сама система
                if (now.isEmpty()) shell.setNetworkChain(false)
            }
        } catch (e: ShellUnavailable) {
            return e.message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "net block $packageName", e)
            return context.getString(R.string.error, e.message)
        }

        val sinceKey = Key.NET_SINCE_PREFIX + packageName
        val pending = waitingReboot(context).toMutableSet()
        // Правило Samsung в ядре, только если оно уже было при последней загрузке
        val stuck = !block && prefs.getInt(sinceKey, boot) < boot
        // Закрыли снова, пока старое правило ещё в ядре: оно никуда не делось, помним загрузку до этой
        val since = if (packageName in pending) boot - 1 else boot
        if (block) pending -= packageName else if (stuck) pending += packageName
        prefs.edit().apply {
            putStringSet(Key.NET_BLOCKED, now)
            if (block) putInt(sinceKey, since) else remove(sinceKey)
            putStringSet(Key.NET_PENDING, pending)
            putInt(Key.NET_PENDING_BOOT, boot)
        }.apply()
        return if (stuck) context.getString(R.string.net_after_reboot) else null
    }

    /**
     * Закрыть интернет сразу многим, одним подключением к Shizuku (восстановление из файла).
     * Неустановленные пропускаются. Возвращает закрытые. Бросает ShellUnavailable.
     */
    suspend fun blockAll(context: Context, names: Set<String>): Set<String> =
        withContext(Dispatchers.IO) { mutex.withLock { blockAllLocked(context, names) } }

    private suspend fun blockAllLocked(context: Context, names: Set<String>): Set<String> {
        val targets = names.mapNotNull { name -> uidOf(context, name)?.let { name to it } }
        if (targets.isEmpty()) return emptySet()
        val done = mutableSetOf<String>()
        Shell.use(context) { shell ->
            check(shell.setNetworkChain(true) == 0) { context.getString(R.string.firewall_off) }
            for ((name, uid) in targets) {
                if (shell.setNetworking(name, false) == 0 && shell.setPersistentRule(uid, false)) done += name
            }
        }
        val boot = bootCount(context)
        prefs(context).edit().apply {
            putStringSet(Key.NET_BLOCKED, blocked(context) + done)
            done.forEach { putInt(Key.NET_SINCE_PREFIX + it, boot) }
            putStringSet(Key.NET_PENDING, waitingReboot(context) - done)
            putInt(Key.NET_PENDING_BOOT, boot)
        }.apply()
        return done
    }

    /**
     * Все приложения с доступом в интернет: свои и системные (без иконки на рабочем столе тоже).
     * Запрет ставится на uid, а не на пакет, поэтому в списке нет ядра системы (uid < 10000: закрыть сеть
     * uid 1000 — закрыть её самой системе, а uid 2000 — adb и Shizuku, и снять такое без перезагрузки
     * уже нельзя), приложений, чей uid делят несколько пакетов (запрет задел бы соседей), и Shizuku.
     */
    suspend fun apps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        pm.getInstalledApplications(0)
            .filter { app ->
                app.packageName != context.packageName && app.packageName != SHIZUKU &&
                    app.uid >= Process.FIRST_APPLICATION_UID &&
                    // sharedUserId объявляют и одиночки (Firefox): важно, делит ли uid кто-то ещё
                    (pm.getPackagesForUid(app.uid)?.size ?: 0) <= 1 &&
                    pm.checkPermission(Manifest.permission.INTERNET, app.packageName) == PackageManager.PERMISSION_GRANTED
            }
            .map { AppList.entry(pm, it) }
    }

    private fun uidOf(context: Context, name: String): Int? = try {
        context.packageManager.getApplicationInfo(name, 0).uid
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private const val SHIZUKU = "moe.shizuku.privileged.api"

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}
