package com.notnex.foldhelper

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.text.format.DateFormat
import android.util.Log
import android.widget.RemoteViews
import rikka.shizuku.Shizuku
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ёмкость (ASOC) Samsung отдаёт и штатно, как BATTERY_PROPERTY_STATE_OF_HEALTH: нужно право BATTERY_STATS,
 * оно выдаётся через adb. Циклы есть только в `dumpsys battery` (стандартный cycle_count Samsung не заполняет),
 * а его приложению читать нельзя даже с правом DUMP — только через Shizuku.
 */
data class BatteryHealth(val asoc: Int?, val cycles: Int?, val readAt: Long) {
    companion object {
        private const val ASOC = "battery_asoc"
        private const val CYCLES = "battery_cycles"
        private const val READ_AT = "battery_read_at"

        private const val FRESH_MS = 60_000L

        private val mutex = Mutex()

        /** BatteryManager.BATTERY_PROPERTY_STATE_OF_HEALTH: системный API, в SDK скрыт. */
        private const val STATE_OF_HEALTH = 10

        /** Свежие значения, а чего не прочитать — последние сохранённые. force — в обход кеша. */
        suspend fun read(context: Context, force: Boolean = false): BatteryHealth = mutex.withLock {
            withContext(Dispatchers.IO) { readLocked(context, force) }
        }

        private suspend fun readLocked(context: Context, force: Boolean): BatteryHealth {
            // Экран и виджет часто спрашивают одновременно: износ за минуту не меняется.
            // Но если циклов нет, а Shizuku уже появился, ждать минуту незачем
            val recent = System.currentTimeMillis() - prefs(context).getLong(READ_AT, 0) < FRESH_MS
            val missingCycles = prefs(context).getInt(CYCLES, -1) < 0 && Shizuku.pingBinder()
            if (!force && recent && !missingCycles) return saved(context)
            val edit = prefs(context).edit()
            var fresh = false
            ownAsoc(context)?.let {
                edit.putInt(ASOC, it)
                fresh = true
            }
            try {
                val dump = Shell.use(context) { it.batteryDump() }
                value(dump, "mSavedBatteryAsoc")?.let { edit.putInt(ASOC, it) }
                // Samsung считает в сотых долях цикла
                value(dump, "mSavedBatteryUsage")?.div(100)?.let {
                    edit.putInt(CYCLES, it)
                    fresh = true
                }
            } catch (e: ShellUnavailable) {
                Log.i(TAG, "battery: ${e.message}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "battery read failed", e)
            }
            if (fresh) edit.putLong(READ_AT, System.currentTimeMillis())
            edit.apply()
            return saved(context)
        }

        /** null — нет права BATTERY_STATS или прошивка значение не отдаёт. */
        private fun ownAsoc(context: Context): Int? {
            if (context.checkSelfPermission(Manifest.permission.BATTERY_STATS) != PackageManager.PERMISSION_GRANTED) return null
            return context.getSystemService(BatteryManager::class.java)
                .getIntProperty(STATE_OF_HEALTH)
                .takeIf { it in 1..100 }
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

    fun readAtText(context: Context): String =
        if (readAt == 0L) context.getString(R.string.battery_not_read) else DateFormat.format("dd.MM HH:mm", readAt).toString()

    val asocText: String get() = asoc?.let { "$it %" } ?: "—"
    val cyclesText: String get() = cycles?.toString() ?: "—"
}

class BatteryWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        appScope.launch {
            try {
                render(app, manager, ids)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val health = BatteryHealth.read(context)
            val views = RemoteViews(context.packageName, R.layout.widget_battery)
            views.setTextViewText(R.id.asoc, health.asocText)
            views.setTextViewText(R.id.cycles, health.cyclesText)
            views.setProgressBar(R.id.bar, 100, health.asoc ?: 0, false)
            // Тап открывает приложение; оно при открытии само перерисовывает виджет
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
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
