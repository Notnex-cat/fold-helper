package com.notnex.foldhelper

import android.os.IBinder
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess

/**
 * Работает в процессе Shizuku с правами shell. Умеет ровно это: pm (ссылки, включение и отключение приложений), dumpsys, cmd connectivity
 * и правила Samsung «Wi-Fi» и «мобильные данные» для одного приложения.
 */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun allowAllLinks(packageName: String, userId: Int): Int =
        run("pm", "set-app-links-user-selection", "--user", userId.toString(), "--package", packageName, "true", "all")

    override fun setAppEnabled(packageName: String, enabled: Boolean, userId: Int): Int =
        run("pm", if (enabled) "enable" else "disable-user", "--user", userId.toString(), packageName)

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
}
