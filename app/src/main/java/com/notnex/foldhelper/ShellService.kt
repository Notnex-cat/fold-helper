package com.notnex.foldhelper

import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Работает в процессе Shizuku с правами shell. Умеет ровно это: pm (ссылки, включение и отключение приложений), dumpsys, cmd connectivity
 * и правила Samsung «Wi-Fi» и «мобильные данные» для одного приложения, а также appops set (доступ к данным об использовании).
 * Плюс файловые операции строго внутри Android/data и Android/obb (для [AndroidDataProvider])
 * и установка собственного обновления (cmd package install).
 */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun allowAllLinks(packageName: String, userId: Int): Int =
        run("pm", "set-app-links-user-selection", "--user", userId.toString(), "--package", packageName, "true", "all")

    override fun setAppEnabled(packageName: String, enabled: Boolean, userId: Int): Int =
        run("pm", if (enabled) "enable" else "disable-user", "--user", userId.toString(), packageName)

    /** Только операция вида GET_USAGE_STATS и известный режим: строки идут в команду как отдельные аргументы. */
    override fun setAppOp(packageName: String, op: String, mode: String): Int {
        require(op.matches(Regex("[A-Z_]+")) && mode in APP_OP_MODES) { "Bad appops arguments" }
        return run("appops", "set", packageName, op, mode)
    }

    /**
     * Ставит APK поверх с обходом блокировки низкого targetSdk: обычный установщик приложение с targetSdk 22 не примет.
     * Поток идёт в stdin (-S размер), вывод команды уходит в лог. Результат — код выхода, 0 — успех.
     * После успешной установки тот же sh запускает приложение заново: система убивает его при обновлении, а вместе с ним
     * может погибнуть и эта служба, но дочерний sh от shell доживает. Вывод пишется в файл, а не в канал службы,
     * чтобы обрыв канала не уронил команду.
     */
    override fun installApk(apk: ParcelFileDescriptor, size: Long): Int {
        apk.use { pfd ->
            require(size > 0 && pfd.statSize == size) { "Bad APK size" }
            // Запуск — через 0,3 с и в фоне: сразу после установки One UI сам открывает и закрывает обновлённое приложение,
            // и одновременный запуск уводил задачу назад, к лаунчеру (проверено на Fold7)
            val script = "cmd package install -r --bypass-low-target-sdk-block -S $size > $INSTALL_LOG 2>&1 && " +
                "{ (sleep 0.3; am start -n $SELF_ACTIVITY) > /dev/null 2>&1 & }"
            val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
            // Вывод читается отдельно: иначе полный буфер остановил бы команду, пока мы ещё пишем в stdin
            val output = StringBuilder()
            val reader = thread(isDaemon = true) { output.append(process.inputStream.bufferedReader().readText()) }
            var copied = true
            try {
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                    process.outputStream.use { input.copyTo(it) }
                }
            } catch (e: IOException) {
                // Команда могла закончиться раньше: причина будет в её выводе и коде
                Log.w(TAG, "install: copy failed", e)
                copied = false
            }
            val code = process.waitFor()
            reader.join()
            val log = runCatching { java.io.File(INSTALL_LOG).readText() }.getOrDefault("")
            Log.i(TAG, "install: code=$code ${(log + output).trim()}")
            return if (code == 0 && !copied) -1 else code
        }
    }

    override fun setNetworkChain(enabled: Boolean): Int =
        run("cmd", "connectivity", "set-chain3-enabled", enabled.toString())

    override fun setNetworking(packageName: String, enabled: Boolean): Int =
        run("cmd", "connectivity", "set-package-networking-enabled", enabled.toString(), packageName)

    /**
     * Правила Samsung в INetworkPolicyManager, вызов по имени: номера транзакций меняются с прошивкой.
     * Shell правило записать может, а применить сразу — нет («Only available to AID_SYSTEM»):
     * сохранённое правило система применяет сама при загрузке. Результат проверяется чтением.
     */
    override fun setPersistentRule(uid: Int, allow: Boolean): Boolean {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "netpolicy") as IBinder
        val policy = Class.forName("android.net.INetworkPolicyManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val type = policy.javaClass
        for (name in listOf("setFirewallRuleWifi", "setFirewallRuleMobileData")) {
            try {
                type.getMethod(name, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).invoke(policy, uid, allow)
            } catch (e: InvocationTargetException) {
                if (e.cause !is SecurityException) throw e
            }
        }
        return listOf("getFirewallRuleWifi", "getFirewallRuleMobileData").all { name ->
            type.getMethod(name, Int::class.javaPrimitiveType).invoke(policy, uid) == allow
        }
    }

    private fun run(vararg command: String): Int =
        ProcessBuilder(*command).redirectErrorStream(true).start().let { process ->
            process.inputStream.readBytes()
            process.waitFor()
        }

    override fun batteryDump(): String =
        ProcessBuilder("dumpsys", "battery").start().let { process ->
            val dump = process.inputStream.bufferedReader().readText()
            process.waitFor()
            dump
        }

    /**
     * Каждый файловый метод сначала проверяет путь: канонический (после разбора ссылок и «..»)
     * должен лежать в Android/data или Android/obb, иначе SecurityException.
     */
    private fun checked(path: String): File {
        val file = File(path).canonicalFile
        val inside = ROOTS.any { root -> file.path == root || file.path.startsWith("$root/") }
        if (!inside) throw SecurityException("Path is outside Android/data and Android/obb")
        return file
    }

    /**
     * Сами каталоги Android/data и Android/obb нельзя ни создавать, ни удалять, ни переименовывать.
     * Ссылка в конце пути не разворачивается: проверяется канонический родитель, а меняется сама ссылка,
     * иначе удаление ссылки снесло бы каталог, на который она указывает.
     */
    private fun checkedBelowRoot(path: String): File {
        val raw = File(path)
        val name = raw.name
        if (name.isEmpty() || name == "." || name == "..") throw SecurityException("Bad file name")
        val parent = checked(raw.parentFile?.path ?: throw SecurityException("No parent directory"))
        val file = File(parent, name)
        if (file.path in ROOTS) throw SecurityException("Root directories cannot be changed")
        return file
    }

    private fun describe(file: File): String {
        val directory = file.isDirectory
        return "${if (directory) 'd' else 'f'}|${if (directory) 0 else file.length()}|${file.lastModified()}|${file.name}"
    }

    /** Страница списка по имени: весь список большой папки (кеш на тысячи файлов) не влез бы в одну транзакцию binder. */
    override fun listDir(path: String, offset: Int, limit: Int): List<String>? =
        checked(path).listFiles()?.sortedBy { it.name }?.drop(offset.coerceAtLeast(0))?.take(limit.coerceIn(1, 1000))?.map { describe(it) }

    override fun stat(path: String): String? = checked(path).let { if (it.exists()) describe(it) else null }

    override fun openFile(path: String, mode: String): ParcelFileDescriptor? {
        val file = checked(path)
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        } catch (e: IOException) {
            // Проверяемое исключение через binder уронило бы весь процесс службы
            null
        }
    }

    override fun createFile(path: String, directory: Boolean): Boolean {
        val file = checkedBelowRoot(path)
        return try {
            if (file.exists()) false else if (directory) file.mkdir() else file.createNewFile()
        } catch (e: IOException) {
            false
        }
    }

    override fun deletePath(path: String): Boolean = deleteTree(checkedBelowRoot(path))

    override fun renamePath(from: String, to: String): Boolean {
        val source = checkedBelowRoot(from)
        val target = checkedBelowRoot(to)
        return !target.exists() && source.renameTo(target)
    }

    /** Ссылки не разворачиваются: удаляется сама ссылка, а не то, на что она указывает. */
    private fun deleteTree(file: File): Boolean {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        return file.delete() || !Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    }

    private companion object {
        private const val INSTALL_LOG = "/data/local/tmp/foldhelper-install.log"
        private const val SELF_ACTIVITY = "com.notnex.foldhelper/.MainActivity"
        val APP_OP_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
        val ROOTS = listOf("/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb").map { File(it).canonicalPath }
    }
}
