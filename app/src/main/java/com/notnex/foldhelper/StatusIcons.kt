package com.notnex.foldhelper

import androidx.annotation.StringRes
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Скрытие значков строки состояния через `icon_blacklist`: SystemUI не показывает перечисленные слоты.
 * Слоты, которых нет в списке ниже (уже скрытые кем-то ещё), не трогаются.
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

    private fun read(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, KEY).orEmpty()
            .split(',').map(String::trim).filter(String::isNotEmpty)

    fun hidden(context: Context): Set<String> = read(context).toSet()

    fun isHidden(hidden: Set<String>, icon: Icon): Boolean = icon.slots.all { it in hidden }

    fun set(context: Context, icon: Icon, hide: Boolean) {
        val current = read(context)
        val next = if (hide) (current + icon.slots).distinct() else current.filter { it !in icon.slots }
        try {
            Settings.Secure.putString(context.contentResolver, KEY, next.joinToString(","))
        } catch (e: SecurityException) {
            // Нет WRITE_SECURE_SETTINGS: выдаётся через adb shell pm grant
            Log.e(TAG, "no access to $KEY", e)
        }
    }
}
