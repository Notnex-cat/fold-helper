package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Закрытые системные настройки. Современным приложениям система их менять не даёт
 * («You cannot change private secure settings»), а приложению с targetSdk 22 — даёт
 * обычным WRITE_SETTINGS. Поэтому Fold Helper собран под старый targetSdk.
 */
object SystemSettings {
    fun getInt(context: Context, key: String, default: Int): Int =
        Settings.System.getInt(context.contentResolver, key, default)

    /**
     * Запись в Settings.Secure/Global. false — нет WRITE_SECURE_SETTINGS (выдаётся через adb shell pm grant),
     * причина уже в логе.
     */
    fun writeGuarded(key: String, write: () -> Unit): Boolean = try {
        write()
        true
    } catch (e: SecurityException) {
        Log.e(TAG, "no access to $key", e)
        false
    }

    /** false — запись не удалась: значит, приложение собрано под новый targetSdk или нет разрешения. */
    fun putInt(context: Context, key: String, value: Int): Boolean = try {
        Settings.System.putInt(context.contentResolver, key, value) && getInt(context, key, -1) == value
    } catch (e: RuntimeException) {
        Log.e(TAG, "no access to $key", e)
        false
    }

    /** false — запись не удалась, как у [putInt]. */
    fun putString(context: Context, key: String, value: String): Boolean = try {
        Settings.System.putString(context.contentResolver, key, value) &&
            Settings.System.getString(context.contentResolver, key) == value
    } catch (e: RuntimeException) {
        Log.e(TAG, "no access to $key", e)
        false
    }
}
