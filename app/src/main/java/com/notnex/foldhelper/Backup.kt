package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Экспорт и импорт настроек в JSON-файл: настройки самого приложения (DPI и яркость по экранам, переключатели),
 * системные значения, которыми оно управляет, а также отключённые приложения и запреты интернета —
 * чтобы после сброса телефона импорт вернул всё как было. Последние два восстанавливает [Restore] через Shizuku.
 */
object Backup {
    private const val APP = "Fold Helper"
    private const val FORMAT = 1
    private const val ICONS = "icon_blacklist"

    /**
     * Результат импорта: [applied] — настройки записаны (тогда нужен [applyNow]), [error] — что пошло не так.
     * Не принятый файл (не наш, битый) — applied = false: ничего не записано.
     */
    class ImportResult(val applied: Boolean, val error: String?)

    /**
     * Состояние текущего экрана, кеши, очередь восстановления и то, что приложение берёт из системы, не переносятся.
     * Очередь уходит в файл отдельными списками, а LINKS_SINCE привязан к этому телефону.
     */
    private fun portable(key: String): Boolean =
        key != Key.LAST_SCREEN && key != Key.LAST_APPLY_AT && key != Key.PENDING_DPI && key != Key.LINKS_STATUS && key != Key.LINKS_SINCE &&
            key != Key.REFRESH_FORCED && key != Key.REFRESH_MAX_FORCED && key != Key.HIDDEN_ICONS &&
            key != Key.DESKTOP_SAVED_SHOW_IME && key != Key.DESKTOP_LAYOUT &&
            !key.startsWith("seen_") && !key.startsWith("battery_") && !key.startsWith("net_") && !key.startsWith("restore_") &&
            (!key.startsWith("update_") || key == Key.UPDATE_CHECK)

    suspend fun export(context: Context): String = withContext(Dispatchers.IO) {
        val saved = JSONObject()
        for ((key, value) in prefs(context).all) {
            if (!portable(key) || value == null) continue
            val type = when (value) {
                is Boolean -> "boolean"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is String -> "string"
                is Set<*> -> "strings"
                else -> continue
            }
            saved.put(key, JSONObject().put("type", type).put("value", if (value is Set<*>) JSONArray(value) else value))
        }
        val system = JSONObject()
            .put("gesture_hint", GestureHint.isShown(context))
            .put("net_speed", NetSpeed.isOn(context))
            .put("battery_background", BatteryBackground.isShown(context))
            .put("hidden_icons", Settings.Secure.getString(context.contentResolver, ICONS).orEmpty())
            .put("animations", JSONArray(Animations.read(context).map { (it * 100).roundToInt() / 100.0 }))
        JSONObject()
            .put("app", APP)
            .put("format", FORMAT)
            .put("version", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("prefs", saved)
            .put("system", system)
            // Вместе с очередью восстановления: без Shizuku она ещё не применена, и повторный экспорт её не потеряет
            .put("disabled_apps", JSONArray((AppDisable.disabled(context) + Restore.toDisable(context)).sorted()))
            .put("net_blocked", JSONArray((NetBlock.blocked(context) + Restore.toBlock(context)).sorted()))
            .toString(2)
    }

    /** После результата с applied = true на главном потоке вызвать [applyNow]. */
    suspend fun import(context: Context, text: String): ImportResult = withContext(Dispatchers.IO) { importFile(context, text) }

    private suspend fun importFile(context: Context, text: String): ImportResult {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return ImportResult(false, context.getString(R.string.import_not_settings))
        }
        if (root.optString("app") != APP) return ImportResult(false, context.getString(R.string.import_not_ours))
        if (root.optInt("format") > FORMAT) return ImportResult(false, context.getString(R.string.import_newer))

        val saved = root.optJSONObject("prefs") ?: JSONObject()
        val edit = prefs(context).edit()
        // Чего нет в файле, то выключено и там: прежние значения убираем
        prefs(context).all.keys.filter(::portable).forEach(edit::remove)
        for (key in saved.keys()) {
            if (!portable(key)) continue
            val item = saved.getJSONObject(key)
            when (item.optString("type")) {
                "boolean" -> edit.putBoolean(key, item.getBoolean("value"))
                "int" -> edit.putInt(key, item.getInt("value"))
                "long" -> edit.putLong(key, item.getLong("value"))
                "float" -> edit.putFloat(key, item.getDouble("value").toFloat())
                "string" -> edit.putString(key, item.getString("value"))
                "strings" -> item.getJSONArray("value").let { list ->
                    edit.putStringSet(key, (0 until list.length()).map(list::getString).toSet())
                }
            }
        }
        // Отсчёт проверки ссылок — с момента импорта, а не с даты на старом телефоне
        if (saved.optJSONObject(Key.LINKS)?.optBoolean("value") == true) edit.putLong(Key.LINKS_SINCE, System.currentTimeMillis())
        edit.apply()

        // Дальше настройки уже записаны: ошибку запоминаем и доводим импорт до конца
        var error: String? = null

        root.optJSONObject("system")?.let { system ->
            if (system.has("gesture_hint")) GestureHint.set(context, system.getBoolean("gesture_hint"))
            if (system.has("net_speed")) NetSpeed.set(context, system.getBoolean("net_speed"))
            if (system.has("battery_background")) BatteryBackground.set(context, system.getBoolean("battery_background"))
            if (system.has("hidden_icons")) {
                if (!StatusIcons.restore(context, system.getString("hidden_icons"))) error = context.getString(R.string.no_write_secure_settings)
            }
            system.optJSONArray("animations")?.let { scales ->
                for (i in 0 until minOf(scales.length(), 3)) Animations.set(context, i, scales.getDouble(i).toFloat())
            }
        }

        // Отключение и запреты интернета — в очередь: их применит Restore, когда будет Shizuku
        fun list(name: String): Set<String> =
            root.optJSONArray(name)?.let { a -> (0 until a.length()).map(a::getString).toSet() } ?: emptySet()
        Restore.save(
            context,
            list("disabled_apps") - AppDisable.disabled(context),
            list("net_blocked") - NetBlock.blocked(context),
        )

        return ImportResult(true, error)
    }

    /** Применить сразу: жест слева, DPI и яркость текущего экрана, проверку ссылок. На главном потоке. */
    fun applyNow(context: Context) {
        // set, а не sync: выключенный в файле жест должен действительно вернуться
        Guard.set(context, Guard.isOn(context))
        prefs(context).edit().remove(Key.LAST_SCREEN).apply()
        Screens.sync(context)
        Screens.apply(context, force = true)
        Links.schedule(context)
    }

}
