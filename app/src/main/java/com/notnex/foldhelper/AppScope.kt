package com.notnex.foldhelper

import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Работа, которая должна дойти до конца и после закрытия окна: восстановление, запрет интернета,
 * отключение приложений, ссылки, импорт и экспорт. Всё, что нужно только экрану, живёт в lifecycleScope.
 */
val appScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Main.immediate +
        CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed", e) },
)

/** Растёт, когда фоновая работа поменяла данные: открытое окно по нему перечитывает состояние. */
object DataChanged {
    private val counter = MutableStateFlow(0)
    val flow: StateFlow<Int> = counter.asStateFlow()

    fun notifyChanged() = counter.update { it + 1 }
}
