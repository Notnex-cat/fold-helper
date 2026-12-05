package com.notnex.foldhelper

import androidx.annotation.StringRes
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Скрытие значков строки состояния через `icon_blacklist`: SystemUI не показывает перечисленные слоты.
 * Слоты, которых нет в списке ниже (уже скрытые кем-то ещё), не трогаются.
 * One UI может сбросить список при загрузке, поэтому слоты, скрытые через приложение, храним сами ([Key.HIDDEN_ICONS])
 * и, как [Guard], возвращаем их заданием по URI.
 */
object StatusIcons {
    private const val KEY = "icon_blacklist"

    /** Название в интерфейсе и слоты SystemUI (из `config_statusBarIcons` на SM-F966B). Батареи нет: Samsung рисует её отдельно, и список скрытых на неё не действует. */
    class Icon(@StringRes val title: Int, val slots: List<String>)

    val ALL = listOf(
        Icon(R.string.icon_alarm, listOf("alarm_clock")),
        Icon(R.string.icon_volume, listOf("volume")),
        Icon(R.string.icon_zen, listOf("zen")),
        Icon(R.string.icon_vpn, listOf("vpn")),
        Icon(R.string.icon_wifi, listOf("wifi")),
        Icon(R.string.icon_mobile, listOf("mobile", "mobile2", "stacked_mobile")),
        Icon(R.string.icon_volte, listOf("ims_volte", "ims_volte2")),
        Icon(R.string.icon_bluetooth, listOf("bluetooth")),
        Icon(R.string.icon_bluetooth_connected, listOf("bluetooth_connected")),
        Icon(R.string.icon_nfc, listOf("nfc")),
        Icon(R.string.icon_airplane, listOf("airplane")),
        Icon(R.string.icon_hotspot, listOf("hotspot")),
        Icon(R.string.icon_bt_tethering, listOf("bt_tethering")),
        Icon(R.string.icon_location, listOf("location")),
        Icon(R.string.icon_camera, listOf("camera")),
        Icon(R.string.icon_microphone, listOf("microphone")),
        Icon(R.string.icon_mute, listOf("mute")),
        Icon(R.string.icon_speakerphone, listOf("speakerphone")),
        Icon(R.string.icon_headset, listOf("headset")),
        Icon(R.string.icon_rotate, listOf("rotate")),
        Icon(R.string.icon_power_saver, listOf("power_saver")),
        Icon(R.string.icon_data_saver, listOf("data_saver")),
        Icon(R.string.icon_sensors_off, listOf("sensors_off")),
        Icon(R.string.icon_sync, listOf("sync_active", "sync_failing")),
        Icon(R.string.icon_screen_record, listOf("screen_record")),
        Icon(R.string.icon_cast, listOf("cast")),
        Icon(R.string.icon_managed_profile, listOf("managed_profile")),
        Icon(R.string.icon_satellite, listOf("satellite")),
    )

    private val appSlots: Set<String> = ALL.flatMap { it.slots }.toSet()

    private fun read(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, KEY).orEmpty()
            .split(',').map(String::trim).filter(String::isNotEmpty)

    /** Слоты, которые должны быть скрыты. Пока набора нет (обновились с версии без него), берутся слоты из списка приложения, скрытые сейчас в системе. */
    private fun desired(context: Context): Set<String> {
        val prefs = prefs(context)
        prefs.getStringSet(Key.HIDDEN_ICONS, null)?.let { return it }
        val initial = read(context).filter { it in appSlots }.toSet()
        prefs.edit().putStringSet(Key.HIDDEN_ICONS, initial).apply()
        return initial
    }

    /** Для экрана: система плюс желаемое, чтобы переключатели не мигали, пока значение не вернулось. */
    fun hidden(context: Context): Set<String> = read(context).toSet() + desired(context)

    fun isHidden(hidden: Set<String>, icon: Icon): Boolean = icon.slots.all { it in hidden }

    fun set(context: Context, icon: Icon, hide: Boolean) {
        val wanted = desired(context)
        prefs(context).edit().putStringSet(Key.HIDDEN_ICONS, if (hide) wanted + icon.slots else wanted - icon.slots.toSet()).apply()
        if (!hide) write(context, read(context).filter { it !in icon.slots })
        sync(context)
    }

    /** Импорт из файла настроек: весь список как есть (чужие слоты тоже), набор приложения — из него. */
    fun restore(context: Context, raw: String): Boolean {
        val written = write(context, raw.split(',').map(String::trim).filter(String::isNotEmpty))
        prefs(context).edit().putStringSet(Key.HIDDEN_ICONS, raw.split(',').map(String::trim).filter { it in appSlots }.toSet()).apply()
        sync(context)
        return written
    }

    fun sync(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (desired(context).isEmpty()) {
            scheduler.cancel(JOB_STATUS_ICONS)
            return
        }
        enforce(context)
        // Триггер по URI одноразовый, поэтому после каждого срабатывания ставится заново
        val job = contentTriggerJob(context, JOB_STATUS_ICONS, StatusIconsJobService::class.java, listOf(Settings.Secure.getUriFor(KEY)))
        scheduler.schedule(job)
        // Значение могли поменять, пока триггер не был зарегистрирован
        enforce(context)
    }

    /** Добавляет недостающие слоты, чужие не трогает. */
    private fun enforce(context: Context) {
        val current = read(context)
        val missing = desired(context).filter { it !in current }
        if (missing.isNotEmpty()) write(context, current + missing)
    }

    private fun write(context: Context, slots: List<String>): Boolean {
        val value = slots.joinToString(",")
        val written = SystemSettings.writeGuarded(KEY) { Settings.Secure.putString(context.contentResolver, KEY, value) }
        if (written) Log.i(TAG, "$KEY -> $value")
        return written
    }
}

class StatusIconsJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        StatusIcons.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
