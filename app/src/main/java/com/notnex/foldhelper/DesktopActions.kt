package com.notnex.foldhelper

import android.content.Context
import android.os.DeadObjectException
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Действия панели над службой: окна, запись экрана, запомненные окна. Binder-вызовы идут в Dispatchers.IO. */
object DesktopActions {
    private fun call(bound: IDesktopService, onDead: () -> Unit, block: suspend (IDesktopService) -> Unit) {
        appScope.launch(Dispatchers.IO) {
            try {
                block(bound)
            } catch (e: DeadObjectException) {
                withContext(Dispatchers.Main) { onDead() }
            } catch (e: Exception) {
                Log.w(TAG, "desktop: service call failed", e)
            }
        }
    }

    fun closeActive(bound: IDesktopService, onDead: () -> Unit) = call(bound, onDead) { it.closeActiveWindow() }

    fun toggleMaximize(bound: IDesktopService, onDead: () -> Unit) = call(bound, onDead) { it.toggleMaximizeActive() }

    /** Запускает запись или останавливает идущую. Файл — в Movies/Fold Helper. */
    fun toggleRecording(context: Context, bound: IDesktopService, onDead: () -> Unit) {
        if (DesktopRecorder.recording.value) {
            call(bound, onDead) {
                it.stopRecording()
                withContext(Dispatchers.Main) { DesktopRecorder.stopped(context) }
            }
            return
        }
        val path = DesktopRecorder.newPath()
        call(bound, onDead) {
            val code = it.startRecording(path)
            withContext(Dispatchers.Main) {
                if (code == 0) {
                    DesktopRecorder.started(path)
                } else {
                    Toast.makeText(context, context.getString(R.string.desktop_record_failed, code), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Запоминает открытые окна; если окон нет — стирает запомненное. */
    fun saveLayout(context: Context, bound: IDesktopService, onDead: () -> Unit) = call(bound, onDead) {
        val json = it.saveLayout()
        val count = if (json.isEmpty()) 0 else JSONObject(json).optJSONArray("windows")?.length() ?: 0
        if (count > 0) {
            prefs(context).edit().putString(Key.DESKTOP_LAYOUT, json).apply()
        } else {
            prefs(context).edit().remove(Key.DESKTOP_LAYOUT).apply()
        }
        withContext(Dispatchers.Main) {
            val text = if (count > 0) context.getString(R.string.desktop_layout_saved, count) else context.getString(R.string.desktop_layout_cleared)
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }

    /** Открывает запомненные окна; без запомненного ничего не делает. */
    fun restoreLayout(context: Context, bound: IDesktopService, onDead: () -> Unit) {
        val json = prefs(context).getString(Key.DESKTOP_LAYOUT, null) ?: return
        call(bound, onDead) { it.restoreLayout(json) }
    }
}
