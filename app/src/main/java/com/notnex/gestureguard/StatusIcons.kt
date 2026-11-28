package com.notnex.gestureguard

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
    class Icon(val title: String, val slots: List<String>)

    val ALL = listOf(
        Icon("Будильник", listOf("alarm_clock")),
        Icon("Звук: вибрация и без звука", listOf("volume")),
        Icon("Не беспокоить", listOf("zen")),
        Icon("VPN", listOf("vpn")),
        Icon("Wi-Fi", listOf("wifi")),
        Icon("Мобильная сеть", listOf("mobile", "mobile2", "stacked_mobile")),
        Icon("VoLTE и вызовы по Wi-Fi", listOf("ims_volte", "ims_volte2")),
        Icon("Bluetooth", listOf("bluetooth")),
        Icon("Bluetooth-устройство подключено", listOf("bluetooth_connected")),
        Icon("NFC", listOf("nfc")),
        Icon("Режим полёта", listOf("airplane")),
        Icon("Точка доступа", listOf("hotspot")),
        Icon("Bluetooth-модем", listOf("bt_tethering")),
        Icon("Геолокация", listOf("location")),
        Icon("Камера используется", listOf("camera")),
        Icon("Микрофон используется", listOf("microphone")),
        Icon("Микрофон выключен в звонке", listOf("mute")),
        Icon("Громкая связь", listOf("speakerphone")),
        Icon("Наушники", listOf("headset")),
        Icon("Поворот экрана", listOf("rotate")),
        Icon("Энергосбережение", listOf("power_saver")),
        Icon("Экономия трафика", listOf("data_saver")),
        Icon("Датчики выключены", listOf("sensors_off")),
        Icon("Синхронизация", listOf("sync_active", "sync_failing")),
        Icon("Запись экрана", listOf("screen_record")),
        Icon("Трансляция экрана", listOf("cast")),
        Icon("Рабочий профиль", listOf("managed_profile")),
        Icon("Спутниковая связь", listOf("satellite")),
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
