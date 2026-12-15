package com.notnex.foldhelper

import android.graphics.Rect
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Окна приложений на дисплее-наложении: активное окно (развернуть, закрыть), сохранение и восстановление расположения.
 * Работает в shell-процессе через IActivityTaskManager (рефлексия). Корневые задачи Samsung и лаунчер не трогаются.
 */
class DesktopLayouts(
    /** Id дисплея-наложения; отрицательный — дисплея нет. */
    private val displayId: () -> Int,
    /** Текущий размер дисплея-наложения: во столько разворачивается окно. */
    private val displaySize: () -> Pair<Int, Int>,
) {
    class AppTask(val id: Int, val component: String, val bounds: Rect?) {
        val pkg get() = component.substringBefore('/')
    }

    private val manager: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "activity_task") as IBinder
        Class.forName("android.app.IActivityTaskManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }
    private val managerClass: Class<*> by lazy { Class.forName("android.app.IActivityTaskManager") }

    /** Прежние границы развёрнутых окон по номеру задачи. */
    private val restoreBounds = HashMap<Int, Rect>()

    /** Задачи приложений на дисплее в порядке, в каком их отдаёт система (сверху вниз, как предполагается). */
    fun appTasks(): List<AppTask> {
        val id = displayId()
        if (id < 0) return emptyList()
        val roots = managerClass.getMethod("getAllRootTaskInfosOnDisplay", Int::class.javaPrimitiveType).invoke(manager, id) as List<*>
        val result = mutableListOf<AppTask>()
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
            val bounds = root.javaClass.getField("childTaskBounds").get(root) as? Array<*>
            for ((i, taskId) in ids.withIndex()) {
                val name = names?.getOrNull(i) as? String
                // Контейнеры Samsung (Desk, MinimizedDesk) приходят как "unknown": их не трогать
                if (name == null || '/' !in name || name.substringBefore('/') == LAUNCHER_PACKAGE) continue
                result += AppTask(taskId, name, (bounds?.getOrNull(i) as? Rect)?.let(::Rect))
            }
        }
        return result
    }

    /** Активное окно — первая задача списка; порядок пишется в лог, чтобы его можно было проверить. */
    private fun activeTask(): AppTask? {
        val tasks = appTasks()
        Log.i(TAG, "desktop: tasks ${tasks.map { "${it.id}:${it.component}" }}")
        return tasks.firstOrNull()
    }

    /** Закрывает активное окно; возвращает номер задачи или -1. */
    fun closeActive(): Int {
        val task = activeTask() ?: return -1
        val removed = managerClass.getMethod("removeTask", Int::class.javaPrimitiveType).invoke(manager, task.id) == true
        restoreBounds.remove(task.id)
        Log.i(TAG, "desktop: close ${task.id}:${task.component} -> $removed")
        return if (removed) task.id else -1
    }

    /** Разворачивает активное окно на весь дисплей, а если оно уже развёрнуто нами — возвращает прежние границы. */
    fun toggleMaximizeActive(): Int {
        val task = activeTask() ?: return -1
        val previous = restoreBounds.remove(task.id)
        val target = if (previous != null) {
            previous
        } else {
            val current = task.bounds ?: return -1
            restoreBounds[task.id] = current
            val (width, height) = displaySize()
            Rect(0, 0, width, height)
        }
        resize(task.id, target)
        Log.i(TAG, "desktop: maximize ${task.id}:${task.component} -> $target (restore=${previous != null})")
        return task.id
    }

    private fun resize(taskId: Int, bounds: Rect) {
        managerClass.getMethod("resizeTask", Int::class.javaPrimitiveType, Rect::class.java, Int::class.javaPrimitiveType)
            .invoke(manager, taskId, bounds, RESIZE_MODE_SYSTEM)
    }

    /** Расположение: компонент и границы каждого окна приложения, JSON. */
    fun save(): String {
        val windows = JSONArray()
        for (task in appTasks()) {
            val bounds = task.bounds ?: continue
            windows.put(
                JSONObject().put("component", task.component)
                    .put("l", bounds.left).put("t", bounds.top).put("r", bounds.right).put("b", bounds.bottom),
            )
        }
        Log.i(TAG, "desktop: layout saved, ${windows.length()} windows")
        return JSONObject().put("windows", windows).toString()
    }

    /** Открывает недостающие окна и ставит каждому сохранённые границы; уже открытые окна пакета только двигаются. */
    fun restore(json: String) {
        val id = displayId()
        if (id < 0) return
        val windows = JSONObject(json).optJSONArray("windows") ?: return
        for (i in 0 until windows.length()) {
            val item = windows.getJSONObject(i)
            val component = item.getString("component")
            val bounds = fit(Rect(item.getInt("l"), item.getInt("t"), item.getInt("r"), item.getInt("b")))
            val pkg = component.substringBefore('/')
            try {
                if (appTasks().none { it.pkg == pkg }) {
                    if (!installed(pkg)) {
                        Log.w(TAG, "desktop: layout: $pkg not installed, skipped")
                        continue
                    }
                    launch(id, component, pkg)
                }
                val task = waitTask(pkg) ?: run {
                    Log.w(TAG, "desktop: layout: no window for $pkg")
                    null
                } ?: continue
                resize(task.id, bounds)
                Log.i(TAG, "desktop: layout: ${task.component} -> $bounds")
            } catch (e: Exception) {
                Log.e(TAG, "desktop: layout restore failed for $component", e)
            }
        }
    }

    /** Границы по текущему размеру дисплея: масштаб мог смениться. Больше дисплея — уменьшить, затем сдвинуть внутрь. */
    private fun fit(bounds: Rect): Rect {
        val (displayWidth, displayHeight) = displaySize()
        if (displayWidth <= 0 || displayHeight <= 0) return bounds
        val width = minOf(bounds.width(), displayWidth)
        val height = minOf(bounds.height(), displayHeight)
        val left = bounds.left.coerceIn(0, displayWidth - width)
        val top = bounds.top.coerceIn(0, displayHeight - height)
        return Rect(left, top, left + width, top + height)
    }

    private fun installed(pkg: String): Boolean = runOutput("pm", "path", pkg).contains("package:")

    /** Свободное окно (windowingMode 5); если компонент не запускается — лаунчерная активность пакета. */
    private fun launch(display: Int, component: String, pkg: String) {
        val output = runOutput("am", "start", "--display", display.toString(), "--windowingMode", "5", "-n", component)
        if (!output.contains("Error", ignoreCase = true)) return
        val resolved = runOutput(
            "cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
            "-c", "android.intent.category.LAUNCHER", pkg,
        ).lines().lastOrNull { it.isNotBlank() }?.trim()
        if (resolved == null || '/' !in resolved) {
            Log.w(TAG, "desktop: layout: cannot launch $component: $output")
            return
        }
        runOutput("am", "start", "--display", display.toString(), "--windowingMode", "5", "-n", resolved)
    }

    /** Ждёт до 3 с, пока у пакета появится задача на дисплее. */
    private fun waitTask(pkg: String): AppTask? {
        val deadline = SystemClock.uptimeMillis() + TASK_WAIT_MS
        while (true) {
            appTasks().firstOrNull { it.pkg == pkg }?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            Thread.sleep(100)
        }
    }

    private fun runOutput(vararg command: String): String =
        ProcessBuilder(*command).redirectErrorStream(true).start().let { process ->
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor()
            text
        }

    private companion object {
        const val ACTIVITY_TYPE_HOME = 2
        const val LAUNCHER_PACKAGE = "com.sec.android.app.launcher"
        const val RESIZE_MODE_SYSTEM = 0
        const val TASK_WAIT_MS = 3000L
    }
}
