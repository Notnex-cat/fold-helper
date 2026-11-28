package com.notnex.gestureguard

import android.content.Context
import android.content.SharedPreferences

const val TAG = "GestureGuard"

const val JOB_GUARD = 1
const val JOB_SCREEN = 2
const val JOB_LINKS = 3

fun prefs(context: Context): SharedPreferences =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)

object Key {
    const val BLOCK_LEFT = "block_left"
    const val SCREENS = "screens"
    const val LAST_SCREEN = "last_screen"
    const val LINKS = "links"
    const val LINKS_SINCE = "links_since"
    const val LINKS_STATUS = "links_status"
    const val NET_BLOCKED = "net_blocked"
    /** + пакет: номер загрузки, в которой приложению закрыли интернет. */
    const val NET_SINCE_PREFIX = "net_since_"
    const val NET_PENDING = "net_pending"
    const val NET_PENDING_BOOT = "net_pending_boot"
}
