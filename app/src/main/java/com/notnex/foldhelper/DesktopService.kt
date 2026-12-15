package com.notnex.foldhelper

import android.hardware.display.VirtualDisplay
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Работает в процессе Shizuku с правами shell. Создаёт дисплей-наложение (overlay_display_devices), показывает его
 * зеркалом в Surface окна приложения и впрыскивает на него касания и клавиши. Всё скрытое API — через рефлексию.
 */
class DesktopService : IDesktopService.Stub() {

    private val lock = Any()
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var overlayId = -1
    @Volatile private var mirrorDpi = 0
    @Volatile private var mirrorWidth = 0
    @Volatile private var mirrorHeight = 0
    private val layouts = DesktopLayouts({ overlayId }, { Pair(mirrorWidth, mirrorHeight) })
    private val screenRecording = ScreenRecording()
    @Volatile private var uhid: Uhid? = null

    /** Прежнее значение overlay_display_devices; null — настройки не было. */
    private var previousDevices: String? = null
    private var devicesChanged = false
    private var client: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    @Volatile private var started = false
    private var lastErrorLog = 0L

    // Методы ищутся один раз: инъекция идёт на каждое касание
    private val setDisplayId: Method by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }
    private val inputManager: Any by lazy {
        Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)!!
    }
    private val injectInputEvent: Method by lazy {
        inputManager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }

    private val windowManagerService: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "window") as IBinder
        Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    // Метод берётся у интерфейса: класс прокси закрытый, и вызов по его методу не пройдёт
    private val setDisplayImePolicy: Method by lazy {
        Class.forName("android.view.IWindowManager")
            .getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
    }

    private val activityTaskManager: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "activity_task") as IBinder
        Class.forName("android.app.IActivityTaskManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private val setForcedDensity: Method by lazy {
        Class.forName("android.view.IWindowManager").getMethod(
            "setForcedDisplayDensityForUser",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
    }

    init {
        HiddenApiBypass.addHiddenApiExemptions("L")
        // Служба с daemon(true) сама не завершится: если приложение так и не вызвало start, уходим
        thread(isDaemon = true) {
            Thread.sleep(START_WAIT_MS)
            if (!started) {
                Log.w(TAG, "desktop: start not called, exit")
                exitProcess(0)
            }
        }
    }

    override fun destroy() {
        cleanup()
        exitProcess(0)
    }

    override fun start(width: Int, height: Int, dpi: Int, surface: Surface, client: IBinder): Int {
        synchronized(lock) {
            started = true
            cleanup()
            previousDevices = readDevices()
            // Альбомному дисплею добавляется режим вдвое ниже: для режима ноутбука, переключается без пересоздания дисплея
            // width и height — размер дисплея-наложения; вторая высота чётная
            val modes = if (width > height) "${width}x$height/$dpi|${width}x${height / 2 and 1.inv()}/$dpi" else "${width}x$height/$dpi"
            // Без disable_window_interaction: превью рабочего стола поверх телефона можно двигать и уменьшать щипком
            if (run("settings", "put", "global", DEVICES, modes) != 0) {
                cleanup()
                return -3
            }
            devicesChanged = true
            val id = waitOverlayDisplay()
            if (id < 0) {
                cleanup()
                return -1
            }
            overlayId = id
            mirrorDpi = dpi
            mirrorWidth = width
            mirrorHeight = height
            try {
                virtualDisplay = Class.forName("android.hardware.display.DisplayManager")
                    .getMethod(
                        "createVirtualDisplay",
                        String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Surface::class.java,
                    )
                    .invoke(null, "FoldHelperDesktop", width, height, id, surface) as VirtualDisplay
            } catch (e: Exception) {
                Log.e(TAG, "desktop: mirror failed", e)
                cleanup()
                return -2
            }
            val recipient = IBinder.DeathRecipient {
                Log.i(TAG, "desktop: client died")
                cleanup()
                exitProcess(0)
            }
            try {
                client.linkToDeath(recipient, 0)
            } catch (e: Exception) {
                // Приложение уже погибло
                Log.w(TAG, "desktop: client gone", e)
                cleanup()
                return -4
            }
            this.client = client
            deathRecipient = recipient
            Log.i(TAG, "desktop: started overlay=$id ${width}x$height/$dpi")
            return id
        }
    }

    // Без замка: start может ждать дисплей до 5 с, а setSurface зовётся с главного потока приложения
    override fun setSurface(surface: Surface?) {
        virtualDisplay?.setSurface(surface)
    }

    override fun injectMotion(event: MotionEvent) = inject(event)

    override fun injectKey(event: KeyEvent) = inject(event)

    override fun stop() = cleanup()

    override fun resizeMirror(width: Int, height: Int) {
        try {
            virtualDisplay?.resize(width, height, mirrorDpi)
            mirrorWidth = width
            mirrorHeight = height
        } catch (e: Exception) {
            Log.e(TAG, "desktop: resize failed", e)
        }
    }

    /**
     * Удаляет задачи приложений на дисплее-наложении. Корневые задачи (Desk и другие контейнеры Samsung),
     * домашние и задачи лаунчера остаются. Список удалённых идёт в лог.
     */
    override fun closeAllApps() {
        val id = overlayId
        if (id < 0) return
        try {
            val manager = activityTaskManager
            val managerClass = Class.forName("android.app.IActivityTaskManager")
            val roots = managerClass.getMethod("getAllRootTaskInfosOnDisplay", Int::class.javaPrimitiveType).invoke(manager, id) as List<*>
            val removeTask = managerClass.getMethod("removeTask", Int::class.javaPrimitiveType)
            val removed = mutableListOf<String>()
            for (root in roots) {
                root ?: continue
                val type = try {
                    root.javaClass.getMethod("getActivityType").invoke(root) as Int
                } catch (e: Exception) {
                    -1
                }
                if (type == ACTIVITY_TYPE_HOME) continue
                val ids = root.javaClass.getField("childTaskIds").get(root) as? IntArray ?: continue
                val names = root.javaClass.getField("childTaskNames").get(root) as? Array<*>
                for ((i, taskId) in ids.withIndex()) {
                    val name = names?.getOrNull(i) as? String
                    // Контейнеры Samsung (Desk, MinimizedDesk) без активности приходят как "unknown": их не трогать
                    if (name == null || '/' !in name || name.substringBefore('/') == LAUNCHER_PACKAGE) continue
                    if (removeTask.invoke(manager, taskId) == true) removed += "$taskId:$name"
                }
            }
            Log.i(TAG, "desktop: closed apps $removed")
        } catch (e: Exception) {
            Log.e(TAG, "desktop: close apps failed", e)
        }
    }

    override fun closeActiveWindow(): Int = windowCall("close active") { layouts.closeActive() }

    override fun toggleMaximizeActive(): Int = windowCall("maximize active") { layouts.toggleMaximizeActive() }

    override fun startRecording(path: String): Int = try {
        screenRecording.start(overlayId, mirrorWidth, mirrorHeight, path)
    } catch (e: Exception) {
        Log.e(TAG, "desktop: start recording failed", e)
        -3
    }

    override fun stopRecording() = screenRecording.stop()

    override fun saveLayout(): String = try {
        layouts.save()
    } catch (e: Exception) {
        Log.e(TAG, "desktop: save layout failed", e)
        ""
    }

    override fun restoreLayout(json: String) {
        try {
            layouts.restore(json)
        } catch (e: Exception) {
            Log.e(TAG, "desktop: restore layout failed", e)
        }
    }

    private fun windowCall(what: String, block: () -> Int): Int = try {
        block()
    } catch (e: Exception) {
        Log.e(TAG, "desktop: $what failed", e)
        -1
    }

    override fun setDensity(dpi: Int) {
        val id = overlayId
        if (id < 0) return
        try {
            setForcedDensity.invoke(windowManagerService, id, dpi, 0)
            Log.i(TAG, "desktop: density $dpi (shell)")
        } catch (e: Exception) {
            Log.e(TAG, "desktop: density failed", e)
        }
    }

    override fun setImeOnPhone(onPhone: Boolean) = setImePolicy(if (onPhone) IME_FALLBACK_DISPLAY else IME_LOCAL)

    override fun setImePolicy(policy: Int) {
        val id = overlayId
        if (id < 0) return
        try {
            setDisplayImePolicy.invoke(windowManagerService, id, policy)
            Log.i(TAG, "desktop: ime policy=$policy")
        } catch (e: Exception) {
            Log.e(TAG, "desktop: ime policy failed", e)
        }
    }

    override fun keyboardOpen() {
        synchronized(lock) {
            if (uhid != null) return
            val device = Uhid()
            try {
                device.open()
                uhid = device
                Log.i(TAG, "desktop: keyboard opened")
            } catch (e: Exception) {
                Log.e(TAG, "desktop: keyboard open failed", e)
                device.close()
            }
        }
    }

    override fun keyboardReport(report: ByteArray) {
        try {
            uhid?.input(report)
        } catch (e: Exception) {
            val now = SystemClock.uptimeMillis()
            if (now - lastErrorLog > 1000) {
                lastErrorLog = now
                Log.e(TAG, "desktop: keyboard report failed", e)
            }
        }
    }

    override fun keyboardClose() {
        synchronized(lock) { closeKeyboard() }
    }

    private fun closeKeyboard() {
        val device = uhid ?: return
        uhid = null
        try {
            device.close()
            Log.i(TAG, "desktop: keyboard closed")
        } catch (e: Exception) {
            Log.w(TAG, "desktop: keyboard close failed", e)
        }
    }

    private fun inject(event: InputEvent) {
        val id = overlayId
        if (id < 0) return
        try {
            setDisplayId.invoke(event, id)
            injectInputEvent.invoke(inputManager, event, 0)
        } catch (e: Exception) {
            val now = SystemClock.uptimeMillis()
            if (now - lastErrorLog > 1000) {
                lastErrorLog = now
                Log.e(TAG, "desktop: inject failed", e)
            }
        }
    }

    /** Идемпотентно: вызывается из start, stop, destroy и при гибели приложения. */
    private fun cleanup() = synchronized(lock) {
        screenRecording.stop()
        overlayId = -1
        closeKeyboard()
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: release failed", e)
        }
        virtualDisplay = null
        if (devicesChanged) {
            val previous = previousDevices
            val code = if (previous != null) run("settings", "put", "global", DEVICES, previous) else run("settings", "delete", "global", DEVICES)
            Log.i(TAG, "desktop: overlay settings restored, code=$code")
            devicesChanged = false
        }
        val recipient = deathRecipient
        if (recipient != null) {
            try {
                client?.unlinkToDeath(recipient, 0)
            } catch (e: Exception) {
                // Токен мог уже погибнуть
            }
        }
        client = null
        deathRecipient = null
    }

    private fun readDevices(): String? {
        val process = ProcessBuilder("settings", "get", "global", DEVICES).redirectErrorStream(true).start()
        val value = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        // Остаток убитой сессии (наш или Gadesk) прежним значением не считается, иначе дисплей не исчезнет
        return value.takeUnless { it.isEmpty() || it == "null" || it.contains("disable_window_interaction") || OWN_SPEC.matches(it) }
    }

    private fun run(vararg command: String): Int =
        ProcessBuilder(*command).redirectErrorStream(true).start().let { process ->
            process.inputStream.readBytes()
            process.waitFor()
        }

    /** Ждёт до 5 с дисплей-наложение: id каждый раз новый, узнаётся по uniqueId "overlay:...". */
    private fun waitOverlayDisplay(): Int {
        val deadline = SystemClock.uptimeMillis() + OVERLAY_WAIT_MS
        while (true) {
            findOverlayDisplay()?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return -1
            Thread.sleep(100)
        }
    }

    private fun findOverlayDisplay(): Int? {
        val global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!!
        val ids = global.javaClass.getMethod("getDisplayIds").invoke(global) as IntArray
        val getInfo = global.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
        for (id in ids) {
            val info = getInfo.invoke(global, id) ?: continue
            val uniqueId = info.javaClass.getField("uniqueId").get(info) as? String
            if (uniqueId != null && uniqueId.startsWith("overlay:")) return id
        }
        return null
    }

    private companion object {
        /** Своя спецификация (240 dpi, один или два режима): остаток прошлой сессии, прежним значением не считается. */
        val OWN_SPEC = Regex("""\d+x\d+/240(\|\d+x\d+/240)?""")

        const val DEVICES = "overlay_display_devices"
        const val ACTIVITY_TYPE_HOME = 2
        const val LAUNCHER_PACKAGE = "com.sec.android.app.launcher"
        const val IME_LOCAL = 0
        const val IME_FALLBACK_DISPLAY = 1
        const val START_WAIT_MS = 30_000L
        const val OVERLAY_WAIT_MS = 5000L
    }
}
