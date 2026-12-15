package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.util.Log
import java.util.Locale

/**
 * Язык HID-клавиатуры «Рабочего стола»: раскладка следует за выбранным подтипом системной клавиатуры (IME),
 * подтип переключается записью в selected_input_method_subtype (нужен WRITE_SECURE_SETTINGS).
 * Плюс show_ime_with_hard_keyboard: пока работает наша клавиатура, системная не должна всплывать на дисплее.
 */
object DesktopLanguage {
    // Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE и SHOW_IME_WITH_HARD_KEYBOARD скрыты в SDK
    private const val SUBTYPE_KEY = "selected_input_method_subtype"
    private const val SHOW_IME_KEY = "show_ime_with_hard_keyboard"

    /** Подтипы-клавиатуры текущей IME; пусто, если IME не найдена. */
    private fun subtypes(context: Context): List<InputMethodSubtype> {
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return emptyList()
        val manager = context.getSystemService(InputMethodManager::class.java)
        val method = manager.inputMethodList.firstOrNull { it.id == current } ?: return emptyList()
        return manager.getEnabledInputMethodSubtypeList(method, true).filter { it.mode == "keyboard" }
    }

    private fun currentIndex(context: Context, list: List<InputMethodSubtype>): Int {
        val selected = Settings.Secure.getInt(context.contentResolver, SUBTYPE_KEY, -1)
        return list.indexOfFirst { it.hashCode() == selected }.coerceAtLeast(0)
    }

    /** Код языка текущего подтипа («RU», «EN»); null — подтипов нет. */
    fun label(context: Context): String? {
        val list = subtypes(context)
        if (list.isEmpty()) return null
        return code(list[currentIndex(context, list)])
    }

    /** Следующий подтип по кругу; меньше двух — ничего не делает. */
    fun next(context: Context) {
        val list = subtypes(context)
        if (list.size < 2) return
        val next = list[(currentIndex(context, list) + 1) % list.size]
        SystemSettings.writeGuarded(SUBTYPE_KEY) {
            Settings.Secure.putInt(context.contentResolver, SUBTYPE_KEY, next.hashCode())
        }
    }

    /** Выключает show_ime_with_hard_keyboard, запомнив прежнее значение в prefs (если оно не нулевое). */
    fun suppressSoftIme(context: Context) {
        val prefs = prefs(context)
        // Остаток от упавшей сессии: настоящее значение уже сохранено, не затираем его нулём
        if (prefs.contains(Key.DESKTOP_SAVED_SHOW_IME)) return
        val current = Settings.Secure.getInt(context.contentResolver, SHOW_IME_KEY, 0)
        if (current == 0) return
        prefs.edit().putInt(Key.DESKTOP_SAVED_SHOW_IME, current).commit()
        SystemSettings.writeGuarded(SHOW_IME_KEY) { Settings.Secure.putInt(context.contentResolver, SHOW_IME_KEY, 0) }
        Log.i(TAG, "desktop: show_ime_with_hard_keyboard $current -> 0")
    }

    /** Возвращает сохранённое значение show_ime_with_hard_keyboard, если оно есть. */
    fun restoreSoftIme(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(Key.DESKTOP_SAVED_SHOW_IME)) return
        val saved = prefs.getInt(Key.DESKTOP_SAVED_SHOW_IME, 1)
        SystemSettings.writeGuarded(SHOW_IME_KEY) { Settings.Secure.putInt(context.contentResolver, SHOW_IME_KEY, saved) }
        prefs.edit().remove(Key.DESKTOP_SAVED_SHOW_IME).commit()
        Log.i(TAG, "desktop: show_ime_with_hard_keyboard restored $saved")
    }

    private fun code(subtype: InputMethodSubtype): String =
        Locale.forLanguageTag(subtype.languageTag.ifEmpty { subtype.locale.replace('_', '-') }).language.uppercase()
}
