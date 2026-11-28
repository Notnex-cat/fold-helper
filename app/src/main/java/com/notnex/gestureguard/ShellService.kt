package com.notnex.gestureguard

import kotlin.system.exitProcess

/** Работает в процессе Shizuku с правами shell. Умеет ровно три команды: pm, dumpsys и cmd connectivity. */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun allowAllLinks(packageName: String, userId: Int): Int =
        run("pm", "set-app-links-user-selection", "--user", userId.toString(), "--package", packageName, "true", "all")

    override fun setNetworkChain(enabled: Boolean): Int =
        run("cmd", "connectivity", "set-chain3-enabled", enabled.toString())

    override fun setNetworking(packageName: String, enabled: Boolean): Int =
        run("cmd", "connectivity", "set-package-networking-enabled", enabled.toString(), packageName)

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
