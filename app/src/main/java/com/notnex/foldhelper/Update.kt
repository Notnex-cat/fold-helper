package com.notnex.foldhelper

import android.content.Context
import android.content.pm.PackageManager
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
import rikka.shizuku.Shizuku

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

    /** Куда кладётся скачанный APK: filesDir, а не cacheDir, чтобы система не почистила его до установки. */
    fun apkFile(context: Context): File = File(File(context.filesDir, "update"), ASSET)

    /** Качает APK в filesDir/update и сверяет размер с релизом. [onProgress] — сколько байт уже скачано. */
    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        val file = apkFile(context)
        val dir = file.parentFile!!.apply { mkdirs() }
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

    /** APK скачан и лежит на диске, но Shizuku недоступен: ставится кнопкой, когда он появится. */
    class Downloaded(val info: UpdateInfo, val file: File) : UpdateState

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
        // Файл от уже установленной версии не нужен, даже если проверка выключена
        dropInstalled(context)
        if (!prefs(context).getBoolean(Key.UPDATE_CHECK, true)) return
        val result = UpdateChecker.check(context, force = false)
        if (result.failed) return
        val dismissed = prefs(context).getString(Key.UPDATE_DISMISSED, null)
        show(context, result.info?.takeIf { it.version != dismissed })
    }

    /** Ручная проверка: true — есть новая версия, false — установлена последняя, null — не удалось проверить. */
    suspend fun checkManual(context: Context): Boolean? {
        val result = UpdateChecker.check(context, force = true)
        if (result.failed) return null
        show(context, result.info)
        return result.info != null
    }

    /** Запись «версия|путь» о скачанном APK; null, если её нет или она повреждена. */
    private fun savedDownload(context: Context): Pair<String, File>? {
        val saved = prefs(context).getString(Key.UPDATE_DOWNLOADED, null) ?: return null
        val sep = saved.indexOf('|')
        if (sep <= 0) return null
        return saved.substring(0, sep) to File(saved.substring(sep + 1))
    }

    /** Удаляет скачанный APK и запись о нём. */
    private fun discardDownload(context: Context) {
        UpdateChecker.apkFile(context).delete()
        savedDownload(context)?.second?.delete()
        prefs(context).edit().remove(Key.UPDATE_DOWNLOADED).apply()
    }

    /** Скачанный файл уже не нужен, если установленная версия не старее его версии (установка прошла). */
    private fun dropInstalled(context: Context) {
        val saved = savedDownload(context) ?: return
        if (!UpdateChecker.isNewer(saved.first, UpdateChecker.installedVersion(context))) discardDownload(context)
    }

    /** Файл на месте и его размер совпадает с релизом. */
    private fun fileMatches(file: File, info: UpdateInfo) = file.isFile && (info.size <= 0 || file.length() == info.size)

    private fun show(context: Context, info: UpdateInfo?) {
        // Файл от другой версии (вышла ещё новее) выбрасывается, от этой — поднимает состояние «Скачано»
        val saved = savedDownload(context)
        if (saved != null && saved.first != info?.version) discardDownload(context)
        val downloaded = if (info != null && saved != null && saved.first == info.version && fileMatches(saved.second, info)) saved.second else null
        current.update {
            when {
                busy(it) -> it
                info == null -> UpdateState.None
                downloaded != null -> UpdateState.Downloaded(info, downloaded)
                else -> UpdateState.Available(info)
            }
        }
    }

    /** Без карточки, пока не идёт загрузка: выключенная проверка не должна оставлять её на экране. */
    fun hide() {
        current.update { if (busy(it)) it else UpdateState.None }
    }

    fun dismiss(context: Context) {
        val info = when (val s = current.value) {
            is UpdateState.Available -> s.info
            is UpdateState.Downloaded -> s.info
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
            is UpdateState.Downloaded -> s.info
            is UpdateState.Failed -> s.info
            else -> return null
        }
        return info.pageUrl.takeIf { it.startsWith("https://github.com/") }
    }

    /** Shizuku запущен и разрешение выдано: установка возможна прямо сейчас. */
    fun shizukuReady(): Boolean =
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    /**
     * Скачать (если файла ещё нет) и поставить через Shizuku; без Shizuku APK остаётся на диске в состоянии
     * «Скачано». После успеха система убивает процесс приложения — это ожидаемо.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        val s = current.value
        val info = when (s) {
            is UpdateState.Available -> s.info
            is UpdateState.Downloaded -> s.info
            is UpdateState.Failed -> s.info
            else -> return
        }
        // Уже скачанный файл не качается заново, если он цел
        val ready = (s as? UpdateState.Downloaded)?.file?.takeIf { fileMatches(it, info) }
        appScope.launch {
            var file: File? = ready
            try {
                if (file == null) {
                    current.value = UpdateState.Downloading(info, 0)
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
                    prefs(app).edit().putString(Key.UPDATE_DOWNLOADED, "${info.version}|${file.path}").apply()
                }
                if (!shizukuReady()) {
                    Log.i(TAG, "update: downloaded, waiting for Shizuku")
                    current.value = UpdateState.Downloaded(info, file)
                    return@launch
                }
                current.value = UpdateState.Installing(info)
                val size = file.length()
                Log.i(TAG, "update: installing $size bytes")
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val code = try {
                    Shell.use(app) { it.installApk(pfd, size) }
                } finally {
                    pfd.close()
                }
                Log.i(TAG, "update: installer code=$code")
                // Файл передан установщику; при ошибке он тоже не нужен: следующая попытка скачает заново
                discardDownload(app)
                if (code != 0) fail(app, info, app.getString(R.string.update_install_failed, code))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "update failed", e)
                discardDownload(app)
                fail(app, info, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun fail(context: Context, info: UpdateInfo, message: String) {
        current.value = UpdateState.Failed(info, context.getString(R.string.update_failed, message))
    }
}
