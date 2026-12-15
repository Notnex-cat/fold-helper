package com.notnex.foldhelper

import android.content.Context
import android.content.SharedPreferences
import android.os.Process

const val TAG = "FoldHelper"

const val JOB_GUARD = 1
const val JOB_SCREEN = 2
const val JOB_LINKS = 3
const val JOB_BATTERY_HISTORY = 4
const val JOB_BATTERY_HISTORY_NOW = 5
const val JOB_CPU_LIMIT = 6
const val JOB_NET_SPEED = 7
const val JOB_STATUS_ICONS = 8
const val JOB_BOOT_SYNC = 9

const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
const val SHIZUKU_RELEASES = "https://github.com/RikkaApps/Shizuku/releases"

/** Номер пользователя этого процесса (0 — основной): его ждут команды `pm` и Density. */
fun userId(): Int = Process.myUid() / 100_000

fun prefs(context: Context): SharedPreferences =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)

object Key {
    const val BLOCK_LEFT = "block_left"
    const val CPU_LIMIT = "cpu_limit"
    /** Желаемое состояние скорости сети в строке состояния: One UI сбрасывает системное значение при загрузке. */
    const val NET_SPEED = "net_speed"
    /** Слоты значков строки состояния, скрытые через приложение (набор строк): One UI может сбросить icon_blacklist при загрузке. */
    const val HIDDEN_ICONS = "hidden_icons"
    /** Значение restricted_device_performance до включения [CPU_LIMIT]: его возвращают при выключении. */
    const val CPU_LIMIT_PREVIOUS = "cpu_limit_previous"
    const val SCREENS = "screens"
    const val LAST_SCREEN = "last_screen"
    /** Время (elapsedRealtime) последнего применения экрана: ограничивает окно возврата автоповорота. В экспорт не входит. */
    const val LAST_APPLY_AT = "last_apply_at"
    /** Плотность, которую надо вернуть после «встряски» (процесс могли убить на временном значении). В экспорт не входит. */
    const val PENDING_DPI = "pending_dpi"
    /** Служебный флаг: min_refresh_rate поставило приложение, а не пользователь. В экспорт не входит. */
    const val REFRESH_FORCED = "refresh_forced"
    /** То же для peak_refresh_rate. В экспорт не входит. */
    const val REFRESH_MAX_FORCED = "refresh_max_forced"
    /** Масштаб «Рабочего стола» в процентах (100–200): дисплей-наложение меньше экрана во столько раз. Пользовательская настройка, переносится. */
    const val DESKTOP_ZOOM = "desktop_zoom"
    /** Режим ноутбука «Рабочего стола»: auto (по шарниру), on или off. */
    const val DESKTOP_LAPTOP = "desktop_laptop"
    /** Подложка «Рабочего стола» повёрнута на 180°. */
    const val DESKTOP_FLIPPED = "desktop_flipped"
    /** Ввод по рабочему столу: touch (касание пальцем) или pad (вся картинка как тачпад). */
    const val DESKTOP_INPUT = "desktop_input"
    /** Зажатые Shift и Ctrl на клавиатуре режима ноутбука управляют тачпадом; по умолчанию включено. */
    const val DESKTOP_MODIFIER_GESTURES = "desktop_modifier_gestures"
    /** Сохранённое расположение окон (JSON). Привязано к этому телефону, не переносится. */
    const val DESKTOP_LAYOUT = "desktop_layout"
    /** Прежнее значение show_ime_with_hard_keyboard, пока режим ноутбука его выключил (иначе Gboard всплывает на дисплее). Не переносится. */
    const val DESKTOP_SAVED_SHOW_IME = "desktop_saved_show_ime"
    const val LINKS = "links"
    const val LINKS_SINCE = "links_since"
    const val LINKS_STATUS = "links_status"
    const val NET_BLOCKED = "net_blocked"
    /** + пакет: номер загрузки, в которой приложению закрыли интернет. */
    const val NET_SINCE_PREFIX = "net_since_"
    const val NET_PENDING = "net_pending"
    const val NET_PENDING_BOOT = "net_pending_boot"
    /** Из файла настроек: отключить и закрыть интернет, как только будет Shizuku и сами приложения. */
    const val RESTORE_DISABLE = "restore_disable"
    const val RESTORE_NET = "restore_net"
    /** Режим сводки в разделе «Батарея»: 0 — дневное потребление, 1 — с момента последней зарядки. */
    const val BATTERY_SUMMARY_MODE = "battery_summary_mode"
    /** Проверять обновления на GitHub при запуске (по умолчанию да). Единственный ключ update_*, который входит в экспорт. */
    const val UPDATE_CHECK = "update_check"
    /** Время последней удавшейся проверки и её ответ; не переносятся. */
    const val UPDATE_LAST_CHECK = "update_last_check"
    const val UPDATE_LAST_RELEASE = "update_last_release"
    /** Версия, на которую нажали «Позже». */
    const val UPDATE_DISMISSED = "update_dismissed"
    /** Скачанный, но ещё не установленный APK: «версия|путь». Не переносится. */
    const val UPDATE_DOWNLOADED = "update_downloaded"
}
