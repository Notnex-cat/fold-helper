package com.notnex.gestureguard

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.Log
import android.widget.RemoteViews
import kotlin.concurrent.thread

/** Износ и циклы есть только в `dumpsys battery` от Samsung; приложению он доступен лишь через Shizuku. */
data class BatteryHealth(val asoc: Int?, val cycles: Int?, val readAt: Long) {
    companion object {
        private const val ASOC = "battery_asoc"
        private const val CYCLES = "battery_cycles"
        private const val READ_AT = "battery_read_at"

        private const val FRESH_MS = 60_000L

        /** Свежие значения, а без Shizuku — последние сохранённые. Блокирует поток. */
        @Synchronized
        fun read(context: Context): BatteryHealth {
            // Экран и виджет часто спрашивают одновременно: износ за минуту не меняется
            if (System.currentTimeMillis() - prefs(context).getLong(READ_AT, 0) < FRESH_MS) {
                return saved(context)
            }
            try {
                val dump = Shell.use(context) { it.batteryDump() }
                val asoc = value(dump, "mSavedBatteryAsoc")
                // Samsung считает в сотых долях цикла
                val cycles = value(dump, "mSavedBatteryUsage")?.div(100)
                if (asoc != null && cycles != null) {
                    prefs(context).edit().putInt(ASOC, asoc).putInt(CYCLES, cycles)
                        .putLong(READ_AT, System.currentTimeMillis()).apply()
                }
            } catch (e: ShellUnavailable) {
                Log.i(TAG, "battery: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "battery read failed", e)
            }
            return saved(context)
        }

        private fun saved(context: Context): BatteryHealth {
            val saved = prefs(context)
            return BatteryHealth(
                asoc = saved.getInt(ASOC, -1).takeIf { it >= 0 },
                cycles = saved.getInt(CYCLES, -1).takeIf { it >= 0 },
                readAt = saved.getLong(READ_AT, 0),
            )
        }

        private fun value(dump: String, name: String): Int? =
            Regex("$name: \\[(\\d+)]").find(dump)?.groupValues?.get(1)?.toIntOrNull()
    }

    val readAtText: String
        get() = if (readAt == 0L) "ещё не читались, нужен Shizuku" else DateFormat.format("dd.MM HH:mm", readAt).toString()

    val asocText: String get() = asoc?.let { "$it %" } ?: "—"
    val cyclesText: String get() = cycles?.toString() ?: "—"
}

class BatteryWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        thread {
            render(context, manager, ids)
            pending.finish()
        }
    }

    companion object {
        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val health = BatteryHealth.read(context)
            val views = RemoteViews(context.packageName, R.layout.widget_battery)
            views.setTextViewText(R.id.asoc, health.asocText)
            views.setTextViewText(R.id.cycles, health.cyclesText)
            views.setProgressBar(R.id.bar, 100, health.asoc ?: 0, false)
            // Тап по виджету перечитывает значения
            val refresh = Intent(context, BatteryWidget::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getBroadcast(
                    context, 0, refresh,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            manager.updateAppWidget(ids, views)
            Log.i(TAG, "widget: asoc=${health.asoc} cycles=${health.cycles}")
        }

        fun component(context: Context) = ComponentName(context, BatteryWidget::class.java)

        /** Перерисовать добавленные виджеты: после обновления приложения на них остаётся старый макет. */
        fun refresh(context: Context) {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(component(context))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, BatteryWidget::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            )
        }
    }
}
