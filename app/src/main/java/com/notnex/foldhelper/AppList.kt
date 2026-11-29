package com.notnex.foldhelper

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Приложение в списках «Интернет приложениям» и «Отключение приложений». */
class AppEntry(val packageName: String, val label: String, val system: Boolean)

object AppList {
    private const val SAMSUNG_PRELOAD = "com.samsung.android.app.omcagent"

    /** ApplicationInfo пакета или null, если его нет в системе. */
    fun info(pm: PackageManager, packageName: String, flags: Int = 0): ApplicationInfo? = try {
        pm.getApplicationInfo(packageName, flags)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun entry(pm: PackageManager, app: ApplicationInfo): AppEntry =
        AppEntry(app.packageName, app.loadLabel(pm).toString(), isSystem(pm, app))

    /** Системные — и прошивочные, и предустановки Samsung, которые можно удалить (их ставит omcagent). */
    private fun isSystem(pm: PackageManager, app: ApplicationInfo): Boolean =
        app.flags and ApplicationInfo.FLAG_SYSTEM != 0 || try {
            pm.getInstallSourceInfo(app.packageName).installingPackageName == SAMSUNG_PRELOAD
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    /** Иконка приложения нужного размера; null, если приложения нет. */
    suspend fun icon(context: Context, packageName: String, sizePx: Int): Bitmap? = withContext(Dispatchers.IO) { try {
        val drawable = context.packageManager.getApplicationIcon(packageName)
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also { bitmap ->
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(Canvas(bitmap))
        }
    } catch (e: PackageManager.NameNotFoundException) {
        null
    } }
}
