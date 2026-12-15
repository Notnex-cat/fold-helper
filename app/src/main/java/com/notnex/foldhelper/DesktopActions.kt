package com.notnex.foldhelper

import android.content.Context
import android.os.DeadObjectException
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Действия панели над службой: окна, запись экрана, расположение. Binder-вызовы идут в Dispatchers.IO. */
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

    fun saveLayout(context: Context, bound: IDesktopService, onDead: () -> Unit) = call(bound, onDead) {
        val json = it.saveLayout()
        val count = if (json.isEmpty()) 0 else JSONObject(json).optJSONArray("windows")?.length() ?: 0
        if (count > 0) prefs(context).edit().putString(Key.DESKTOP_LAYOUT, json).apply()
        withContext(Dispatchers.Main) {
            Toast.makeText(context, context.getString(R.string.desktop_layout_saved, count), Toast.LENGTH_LONG).show()
        }
    }

    fun restoreLayout(context: Context, bound: IDesktopService, onDead: () -> Unit) {
        val json = prefs(context).getString(Key.DESKTOP_LAYOUT, null)
        if (json == null) {
            Toast.makeText(context, R.string.desktop_layout_none, Toast.LENGTH_LONG).show()
            return
        }
        call(bound, onDead) { it.restoreLayout(json) }
    }
}
