package com.notnex.foldhelper

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Свежий релиз на GitHub. [apkUrl] null, если в релизе нет FoldHelper.apk: тогда его можно только открыть в браузере. */
class UpdateInfo(
    val version: String,
    val body: String,
    val pageUrl: String,
    val apkUrl: String?,
    val size: Long,
)

/** Итог проверки: [info] — релиз новее установленной версии; [failed] — не удалось спросить GitHub. */
class CheckResult(val info: UpdateInfo?, val failed: Boolean)

/** Запрос последнего релиза и скачивание APK. Только HTTPS, без библиотек. */
object UpdateChecker {
    private const val LATEST = "https://api.github.com/repos/Notnex-cat/fold-helper/releases/latest"
    private const val ASSET = "FoldHelper.apk"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val TIMEOUT_MS = 10_000
    private const val MAX_REDIRECTS = 5

    /**
     * Не чаще раза в сутки: в остальное время берётся сохранённый ответ. [force] — ручная проверка, она идёт всегда
     * и заодно снимает «Позже». Ошибки сети тихие: в лог и в [CheckResult.failed].
     */
    suspend fun check(context: Context, force: Boolean): CheckResult = withContext(Dispatchers.IO) {
        val prefs = prefs(context)
        try {
            val cached = prefs.getString(Key.UPDATE_LAST_RELEASE, null)
            val fresh = System.currentTimeMillis() - prefs.getLong(Key.UPDATE_LAST_CHECK, 0) in 0 until DAY_MS
            val json = if (!force && fresh && cached != null) {
                cached
            } else {
                val connection = request(LATEST, "application/vnd.github+json")
                val text = try {
                    connection.inputStream.bufferedReader().readText()
                } finally {
                    connection.disconnect()
                }
                prefs.edit().putString(Key.UPDATE_LAST_RELEASE, text).putLong(Key.UPDATE_LAST_CHECK, System.currentTimeMillis()).apply()
                text
            }
            if (force) prefs.edit().remove(Key.UPDATE_DISMISSED).apply()
            val info = parse(json)
            CheckResult(info.takeIf { isNewer(it.version, installedVersion(context)) }, failed = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "update check failed", e)
            CheckResult(null, failed = true)
        }
    }

    private fun parse(json: String): UpdateInfo {
        val release = JSONObject(json)
        val assets = release.optJSONArray("assets")
        var apkUrl: String? = null
        var size = 0L
        for (i in 0 until (assets?.length() ?: 0)) {
            val asset = assets!!.getJSONObject(i)
            if (asset.optString("name") == ASSET) {
                apkUrl = asset.optString("browser_download_url").takeIf { it.isNotEmpty() }
                size = asset.optLong("size")
            }
        }
        return UpdateInfo(
            version = release.getString("tag_name").removePrefix("v"),
            body = release.optString("body"),
            pageUrl = release.optString("html_url"),
            apkUrl = apkUrl,
            size = size,
        )
    }

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Версии сравниваются по числам через точку: 4.10 новее 4.9, 4.4.1 новее 4.4. */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(version: String) = version.split('.').map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * GET с ручным разбором переходов: HttpURLConnection сам не переходит между хостами,
     * а ассет релиза отдаётся с github.com через редирект на objects.githubusercontent.com. Только https.
     */
    private fun request(url: String, accept: String?): HttpURLConnection {
        var target = URL(url)
        repeat(MAX_REDIRECTS + 1) {
            if (target.protocol != "https") throw IOException("Not https: $target")
            val connection = target.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "FoldHelper")
            if (accept != null) connection.setRequestProperty("Accept", accept)
            val code = connection.responseCode
            when (code) {
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    target = URL(target, location ?: throw IOException("Redirect without Location"))
                }
                200 -> return connection
                else -> {
                    connection.disconnect()
                    throw IOException("HTTP $code")
                }
            }
        }
        throw IOException("Too many redirects")
    }

    /** Качает APK в cacheDir/update и сверяет размер с релизом. [onProgress] — сколько байт уже скачано. */
    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val file = File(dir, ASSET)
        val temp = File(dir, "$ASSET.part")
        try {
            val connection = request(info.apkUrl ?: throw IOException("No APK in release"), null)
            try {
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            onProgress(done)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (info.size > 0 && temp.length() != info.size) throw IOException(context.getString(R.string.update_size_mismatch))
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Cannot move " + temp.name)
            file
        } finally {
            temp.delete()
        }
    }
}

/** Что сейчас показывает карточка обновления на главном экране. */
sealed interface UpdateState {
    data object None : UpdateState

    class Available(val info: UpdateInfo) : UpdateState

    class Downloading(val info: UpdateInfo, val done: Long) : UpdateState

    class Installing(val info: UpdateInfo) : UpdateState

    class Failed(val info: UpdateInfo, val message: String) : UpdateState
}

/** Общее состояние обновления: загрузка и установка идут в [appScope] и переживают закрытие окна. */
object Updates {
    private val current = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = current.asStateFlow()

    private fun busy(s: UpdateState) = s is UpdateState.Downloading || s is UpdateState.Installing

    /** При запуске: ничего не делает, если проверка выключена; «Позже» прячет уже отклонённую версию. */
    suspend fun autoCheck(context: Context) {
        if (!prefs(context).getBoolean(Key.UPDATE_CHECK, true)) return
        val result = UpdateChecker.check(context, force = false)
        if (result.failed) return
        val dismissed = prefs(context).getString(Key.UPDATE_DISMISSED, null)
        show(result.info?.takeIf { it.version != dismissed })
    }

    /** Ручная проверка: true — есть новая версия, false — установлена последняя, null — не удалось проверить. */
    suspend fun checkManual(context: Context): Boolean? {
        val result = UpdateChecker.check(context, force = true)
        if (result.failed) return null
        show(result.info)
        return result.info != null
    }

    private fun show(info: UpdateInfo?) {
        current.update { if (busy(it)) it else if (info == null) UpdateState.None else UpdateState.Available(info) }
    }

    /** Без карточки, пока не идёт загрузка: выключенная проверка не должна оставлять её на экране. */
    fun hide() {
        current.update { if (busy(it)) it else UpdateState.None }
    }

    fun dismiss(context: Context) {
        val info = when (val s = current.value) {
            is UpdateState.Available -> s.info
            is UpdateState.Failed -> s.info
            else -> return
        }
        prefs(context).edit().putString(Key.UPDATE_DISMISSED, info.version).apply()
        current.value = UpdateState.None
    }

    /** Страница релиза для кнопки «Скачать»; только на github.com. */
    fun pageUrl(): String? {
        val info = when (val s = current.value) {
            is UpdateState.Available -> s.info
            is UpdateState.Failed -> s.info
            else -> return null
        }
        return info.pageUrl.takeIf { it.startsWith("https://github.com/") }
    }

    /** Скачать и поставить через Shizuku. После успеха система убивает процесс приложения — это ожидаемо. */
    fun install(context: Context) {
        val app = context.applicationContext
        val info = when (val s = current.value) {
            is UpdateState.Available -> s.info
            is UpdateState.Failed -> s.info
            else -> return
        }
        appScope.launch {
            current.value = UpdateState.Downloading(info, 0)
            var file: File? = null
            try {
                Log.i(TAG, "update: downloading ${info.version}")
                var last = 0L
                file = UpdateChecker.download(app, info) { done ->
                    // Не чаще раза в 100 мс: кадр карточки стоит дороже, чем кусок файла
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= 100) {
                        last = now
                        current.value = UpdateState.Downloading(info, done)
                    }
                }
                current.value = UpdateState.Installing(info)
                val size = file.length()
                Log.i(TAG, "update: downloaded $size bytes, installing")
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val code = try {
                    Shell.use(app) { it.installApk(pfd, size) }
                } finally {
                    pfd.close()
                }
                Log.i(TAG, "update: installer code=$code")
                if (code != 0) fail(app, info, app.getString(R.string.update_install_failed, code))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "update failed", e)
                fail(app, info, e.message ?: e.javaClass.simpleName)
            } finally {
                file?.delete()
            }
        }
    }

    private fun fail(context: Context, info: UpdateInfo, message: String) {
        current.value = UpdateState.Failed(info, context.getString(R.string.update_failed, message))
    }
}
