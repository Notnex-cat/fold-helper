package com.notnex.foldhelper

import android.content.Context
import android.content.SharedPreferences

const val TAG = "FoldHelper"

const val JOB_GUARD = 1
const val JOB_SCREEN = 2
const val JOB_LINKS = 3

fun prefs(context: Context): SharedPreferences =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)

object Key {
    const val BLOCK_LEFT = "block_left"
    const val SCREENS = "screens"
    const val LAST_SCREEN = "last_screen"
    /** Служебный флаг: min_refresh_rate поставило приложение, а не пользователь. В экспорт не входит. */
    const val REFRESH_FORCED = "refresh_forced"
    /** То же для peak_refresh_rate. В экспорт не входит. */
    const val REFRESH_MAX_FORCED = "refresh_max_forced"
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
}
