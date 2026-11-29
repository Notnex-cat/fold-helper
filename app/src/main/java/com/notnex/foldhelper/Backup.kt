package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings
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

    /** Состояние текущего экрана, кеши и то, что приложение берёт из системы, не переносятся. */
    private fun portable(key: String): Boolean =
        key != Key.LAST_SCREEN && key != Key.LINKS_STATUS && key != Key.REFRESH_FORCED && key != Key.REFRESH_MAX_FORCED &&
            !key.startsWith("seen_") && !key.startsWith("battery_") && !key.startsWith("net_")

    fun export(context: Context): String {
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
            .put("net_speed", NetSpeed.isShown(context))
            .put("battery_background", BatteryBackground.isShown(context))
            .put("hidden_icons", Settings.Secure.getString(context.contentResolver, ICONS).orEmpty())
            .put("animations", JSONArray(Animations.read(context).map { (it * 100).roundToInt() / 100.0 }))
        return JSONObject()
            .put("app", APP)
            .put("format", FORMAT)
            .put("version", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("prefs", saved)
            .put("system", system)
            .put("disabled_apps", JSONArray(AppDisable.disabled(context).sorted()))
            .put("net_blocked", JSONArray(NetBlock.blocked(context).sorted()))
            .toString(2)
    }

    /** Возвращает текст ошибки или null. */
    fun import(context: Context, text: String): String? {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return context.getString(R.string.import_not_settings)
        }
        if (root.optString("app") != APP) return context.getString(R.string.import_not_ours)
        if (root.optInt("format") > FORMAT) return context.getString(R.string.import_newer)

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
        edit.commit()

        root.optJSONObject("system")?.let { system ->
            if (system.has("gesture_hint")) GestureHint.set(context, system.getBoolean("gesture_hint"))
            if (system.has("net_speed")) NetSpeed.set(context, system.getBoolean("net_speed"))
            if (system.has("battery_background")) BatteryBackground.set(context, system.getBoolean("battery_background"))
            if (system.has("hidden_icons")) {
                try {
                    Settings.Secure.putString(context.contentResolver, ICONS, system.getString("hidden_icons"))
                } catch (e: SecurityException) {
                    return context.getString(R.string.no_write_secure_settings)
                }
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

        // Применить сразу: жест слева, DPI и яркость текущего экрана, проверку ссылок
        Guard.sync(context)
        prefs(context).edit().remove(Key.LAST_SCREEN).apply()
        Screens.sync(context)
        Screens.apply(context, force = true)
        Links.schedule(context)
        return null
    }

}
