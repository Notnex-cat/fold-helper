package com.notnex.foldhelper

import android.app.PendingIntent
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.text.format.DateFormat
import android.net.Uri
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.notnex.foldhelper.ui.Actions
import com.notnex.foldhelper.ui.MainScreen
import com.notnex.foldhelper.ui.OneUiTheme
import com.notnex.foldhelper.ui.ScreenState
import com.notnex.foldhelper.ui.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/** Связывает экран настроек на Compose с остальным приложением. */
class MainActivity : ComponentActivity(), Actions {

    /** Считается в фоне: опрос всех пакетов на главном потоке тормозил бы экран. */
    private var disabledApps: Int? = null

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) saveSettings(uri)
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadSettings(uri)
    }

    /** Растёт после каждого изменения: по нему экран перечитывает настройки. */
    private var refresh by mutableIntStateOf(0)

    /** Какой экран показан сейчас. Нужно, чтобы не перерисовываться на каждое событие дисплея. */
    private var shownDisplay = ""

    /** Работает, только пока окно видно: в фоне слушателя нет. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY && Screens.current(this@MainActivity) != shownDisplay) {
                noteScreen()
                reload()
            }
        }

        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { _, _ ->
        reload()
        Restore.start(this)
    }
    private val shizukuBinder = Shizuku.OnBinderReceivedListener {
        reload()
        Restore.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(widgetAdded, IntentFilter(ACTION_WIDGET_ADDED), RECEIVER_NOT_EXPORTED)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
        Shizuku.addBinderReceivedListener(shizukuBinder)
        // Фоновая работа (восстановление, запреты, импорт) могла закончиться, пока окно было другим
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    DataChanged.flow.drop(1).collect {
                        noteScreen()
                        reload()
                        countDisabled()
                    }
                }
                launch { Restore.running.drop(1).collect { reload() } }
            }
        }
        // Раз в сутки (в остальное время — сохранённый ответ), только если проверка не выключена
        val app = applicationContext
        appScope.launch { Updates.autoCheck(app) }
        setContent {
            OneUiTheme {
                val state = remember(refresh) { readState() }
                MainScreen(state, refresh, this)
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(widgetAdded)
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        Shizuku.removeBinderReceivedListener(shizukuBinder)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, null)
    }

    override fun onStop() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        super.onStop()
    }

    // Без DPI: смена плотности и так пересоздаёт окно, а лишний binder-вызов на каждое событие ни к чему
    override fun onResume() {
        super.onResume()
        Guard.sync(this)
        CpuLimit.sync(this)
        NetSpeed.sync(this)
        StatusIcons.sync(this)
        Screens.captureCurrent(this)
        Screens.sync(this)
        Links.schedule(this)
        BatteryWidget.refresh(this)
        noteScreen()
        reload()
        if (Links.isOn(this)) runLinks(all = false)
        val app = applicationContext
        // Запреты интернета могли остаться в системе от прошлой установки
        lifecycleScope.launch { if (NetBlock.sync(app)) reload() }
        countDisabled()
        Restore.start(this)
    }

    override fun installShizuku() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${SHIZUKU_PACKAGE}"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_RELEASES))
        try {
            startActivity(market)
        } catch (e: Exception) {
            startActivity(web)
        }
    }

    override fun setUpdateCheck(on: Boolean) {
        prefs(this).edit().putBoolean(Key.UPDATE_CHECK, on).apply()
        if (on) appScope.launch { Updates.autoCheck(applicationContext) } else Updates.hide()
    }

    override fun checkUpdates() {
        val app = applicationContext
        appScope.launch {
            when (Updates.checkManual(app)) {
                null -> toast(app.getString(R.string.update_check_failed))
                false -> toast(app.getString(R.string.update_up_to_date))
                true -> Unit
            }
        }
    }

    override fun installUpdate() = Updates.install(this)

    override fun dismissUpdate() = Updates.dismiss(this)

    /** Запуск Shizuku; если его нет — страница релизов Shizuku. */
    override fun openShizukuForUpdate() {
        val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_RELEASES))
        try {
            startActivity(launch)
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.update_page_failed))
        }
    }

    override fun openUpdatePage() {
        val url = Updates.pageUrl()
        try {
            if (url == null) throw ActivityNotFoundException()
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.update_page_failed))
        }
    }

    override fun forgetRestore() {
        Restore.forget(this)
        reload()
    }

    private fun countDisabled() {
        val app = applicationContext
        lifecycleScope.launch {
            val count = AppDisable.disabled(app).size
            if (count == disabledApps) return@launch
            disabledApps = count
            reload()
        }
    }

    override fun exportSettings() {
        exportFile.launch("FoldHelper-${DateFormat.format("yyyy-MM-dd", System.currentTimeMillis())}.json")
    }

    override fun importSettings() {
        importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }

    private fun saveSettings(uri: Uri) {
        val app = applicationContext
        appScope.launch {
            val error = try {
                val json = Backup.export(app)
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "export failed", e)
                app.getString(R.string.export_failed, e.message)
            }
            toast(error ?: app.getString(R.string.export_done))
        }
    }

    private fun loadSettings(uri: Uri) {
        val app = applicationContext
        appScope.launch {
            val result = try {
                val text = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                }
                Backup.import(app, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "import failed", e)
                Backup.ImportResult(false, app.getString(R.string.import_failed, e.message))
            }
            // Настройки уже записаны, поэтому применяем их, даже если окно закрыли
            if (result.applied) Backup.applyNow(app)
            toast(result.error ?: app.getString(R.string.import_done))
            DataChanged.notifyChanged()
            if (result.applied) {
                // Shizuku запущен, но без разрешения: сразу спросить, чтобы вернуть остальное
                if (Restore.need(app) == Restore.Need.ALLOW_SHIZUKU) Shizuku.requestPermission(1)
                Restore.start(app)
            }
        }
    }

    private fun reload() {
        refresh++
    }

    /** Запоминает DPI и яркость показанного экрана. Пишет в prefs, поэтому вызывается до reload(), а не из композиции. */
    private fun noteScreen() {
        val here = Screens.current(this)
        Screens.noteDpi(this, here)
        shownDisplay = here
        val brightness = Settings.System
            .getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128).coerceIn(1, 255)
        prefs(this).edit().putInt(Screens.seenBrightnessKey(here), brightness).apply()
    }

    private fun readState(): UiState {
        val prefs = prefs(this)
        val here = Screens.current(this)
        val mode = Screens.mode(this)
        val running = Shizuku.pingBinder()
        return UiState(
            canWriteSecure = checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED,
            canWriteSystem = Settings.System.canWrite(this),
            blockLeft = Guard.isOn(this),
            gestureHint = GestureHint.isShown(this),
            netSpeed = NetSpeed.isOn(this),
            batteryBackground = BatteryBackground.isShown(this),
            passThrough = PassThrough.isOn(this),
            animationScales = Animations.read(this),
            hiddenIcons = StatusIcons.hidden(this),
            autoScreens = Screens.isOn(this),
            here = here,
            widthPx = mode.physicalWidth,
            heightPx = mode.physicalHeight,
            currentDpi = currentDensity(),
            screens = listOf(Screens.INNER, Screens.OUTER).associateWith {
                ScreenState(
                    savedDpi = prefs.getInt(Screens.dpiKey(it), 0),
                    seenDpi = prefs.getInt(Screens.seenDpiKey(it), 420),
                    brightness = prefs.getInt(Screens.brightnessKey(it), 0),
                    // Пока экран ни разу не видели, ориентиром служит середина шкалы, а не ноль
                    seenBrightness = prefs.getInt(Screens.seenBrightnessKey(it), 128),
                    fontScale = prefs.getFloat(Screens.fontKey(it), 0f),
                    rotation = prefs.getInt(Screens.rotationKey(it), -1),
                    minRefresh = prefs.getInt(Screens.minRefreshKey(it), 0),
                    maxRefresh = prefs.getInt(Screens.maxRefreshKey(it), 0),
                )
            },
            shizukuRunning = running,
            shizukuAllowed = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED,
            autoLinks = Links.isOn(this),
            linksStatus = prefs.getString(Key.LINKS_STATUS, null),
            disabledApps = disabledApps,
            restorePending = Restore.pending(this),
            restoreNeed = Restore.need(this),
            restoring = Restore.running.value,
            netBlocked = NetBlock.blocked(this),
            netWaitingReboot = NetBlock.waitingReboot(this),
        )
    }

    private fun currentDensity(): Int = try {
        Density.current()
    } catch (e: Exception) {
        Log.e(TAG, "density read failed", e)
        0
    }

    override fun setBlockLeft(on: Boolean) {
        Guard.set(this, on)
        reload()
    }

    override fun setGestureHint(shown: Boolean) {
        GestureHint.set(this, shown)
        reload()
    }

    override fun setNetSpeed(shown: Boolean) {
        NetSpeed.set(this, shown)
        reload()
    }

    override fun setAnimationScale(index: Int, scale: Float) {
        Animations.set(this, index, scale)
        reload()
    }

    override fun setIconHidden(icon: StatusIcons.Icon, hidden: Boolean) {
        StatusIcons.set(this, icon, hidden)
        reload()
    }

    override fun setBatteryBackground(shown: Boolean) {
        if (!BatteryBackground.set(this, shown)) toast(getString(R.string.battery_background_failed))
        reload()
    }

    override fun setPassThrough(on: Boolean) {
        if (!PassThrough.set(this, on)) toast(getString(R.string.pass_through_failed))
        reload()
    }


    override fun addTile() = requestTile(GuardTileService::class.java, getString(R.string.tile_left), R.drawable.ic_tile)

    override fun addPassThroughTile() =
        requestTile(PassThroughTileService::class.java, getString(R.string.tile_power), R.drawable.ic_tile_power)

    override fun addDesktopTile() =
        requestTile(DesktopTileService::class.java, getString(R.string.tile_desktop), R.drawable.ic_tile_desktop)

    private fun requestTile(service: Class<*>, label: String, icon: Int) {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, service), label, Icon.createWithResource(this, icon), mainExecutor,
        ) {}
    }

    override fun setAutoScreens(on: Boolean) {
        prefs(this).edit().putBoolean(Key.SCREENS, on).remove(Key.LAST_SCREEN).apply()
        Screens.sync(this)
        reload()
    }

    override fun applyDpi(screen: String, text: String, range: IntRange) {
        val value = text.toIntOrNull()
        if (value == null || value !in range) {
            toast(getString(R.string.dpi_out_of_range, range.first, range.last))
            return
        }
        prefs(this).edit().putInt(Screens.dpiKey(screen), value).apply()
        when {
            screen == Screens.current(this) ->
                if (!Screens.setDensity(value)) toast(getString(R.string.dpi_failed))
            Screens.isOn(this) -> toast(getString(R.string.dpi_later))
            else -> toast(getString(R.string.dpi_saved_off))
        }
        noteScreen()
        reload()
    }

    override fun resetDpi(screen: String) {
        prefs(this).edit().remove(Screens.dpiKey(screen)).apply()
        if (screen == Screens.current(this)) {
            try {
                Density.reset()
            } catch (e: Exception) {
                Log.e(TAG, "density reset failed", e)
                toast(getString(R.string.dpi_reset_failed))
            }
        } else {
            toast(getString(R.string.dpi_reset_other))
        }
        noteScreen()
        reload()
    }

    override fun setBrightness(screen: String, value: Int) {
        // Apply(force) перепишет все параметры экрана сохранёнными: сначала забрать то, что менялось из шторки
        Screens.captureCurrent(this)
        prefs(this).edit().putInt(Screens.brightnessKey(screen), value).apply()
        if (screen == Screens.current(this)) Screens.apply(this, force = true)
        reload()
    }

    /**
     * 0 — «Не менять»: снимает значение у обоих экранов, чтобы не оставлять полузаданное состояние.
     * Иначе второму экрану, у которого значения нет, сначала запоминается текущий системный масштаб,
     * чтобы шрифт этого экрана не переехал на другой.
     */
    override fun setFontScale(screen: String, value: Float) {
        Screens.captureCurrent(this)
        val prefs = prefs(this)
        val edit = prefs.edit()
        if (value <= 0f) {
            edit.remove(Screens.fontKey(Screens.INNER)).remove(Screens.fontKey(Screens.OUTER))
        } else {
            val other = if (screen == Screens.INNER) Screens.OUTER else Screens.INNER
            if (!prefs.contains(Screens.fontKey(other))) edit.putFloat(Screens.fontKey(other), Screens.systemFontScale(this))
            edit.putFloat(Screens.fontKey(screen), value)
        }
        edit.apply()
        if (screen == Screens.current(this)) Screens.apply(this, force = true)
        reload()
    }

    // Как у яркости: пишем выбор и сразу применяем, не захватывая значение из системы, чтобы оно не перетёрло выбор
    override fun setRotation(screen: String, value: Int) {
        Screens.captureCurrent(this)
        val edit = prefs(this).edit()
        if (value < 0) edit.remove(Screens.rotationKey(screen)) else edit.putInt(Screens.rotationKey(screen), value)
        edit.apply()
        if (screen == Screens.current(this)) Screens.apply(this, force = true)
        reload()
    }

    /** Минимум выше максимума подтягивает максимум, максимум ниже минимума опускает минимум. */
    override fun setRefreshRate(screen: String, max: Boolean, hz: Int) {
        Screens.captureCurrent(this)
        val prefs = prefs(this)
        val minKey = Screens.minRefreshKey(screen)
        val maxKey = Screens.maxRefreshKey(screen)
        var min = if (max) prefs.getInt(minKey, 0) else hz
        var top = if (max) hz else prefs.getInt(maxKey, 0)
        if (min > 0 && top > 0 && min > top) {
            if (max) min = top else top = min
        }
        prefs.edit().putInt(minKey, min).putInt(maxKey, top).apply()
        if (screen == Screens.current(this)) Screens.apply(this, force = true)
        reload()
    }

    override fun openShizuku() {
        val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launch == null) toast(getString(R.string.shizuku_not_installed)) else startActivity(launch)
    }

    /** Открывает корень Android/data в системных «Файлах»; запасной путь — сама папка. */
    override fun openAndroidData() {
        val attempts = listOf(
            AndroidDataProvider.rootUri(this, "data") to Root.MIME_TYPE_ITEM,
            AndroidDataProvider.documentUri(this, "data") to Document.MIME_TYPE_DIR,
        )
        for ((uri, type) in attempts) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "files: no activity for $uri")
            }
        }
        toast(getString(R.string.files_open_failed))
    }

    override fun requestShizuku() {
        Shizuku.requestPermission(1)
    }

    override fun setAutoLinks(on: Boolean) {
        Links.set(this, on)
        reload()
    }

    override fun enableAllLinks() = runLinks(all = true)

    override fun setNetBlocked(packageName: String, blocked: Boolean) {
        val app = applicationContext
        appScope.launch {
            val error = NetBlock.set(app, packageName, blocked)
            if (error != null) toast(error)
            DataChanged.notifyChanged()
        }
    }

    override fun setAppDisabled(packageName: String, disabled: Boolean, done: (Boolean) -> Unit) {
        val app = applicationContext
        // Само отключение доходит до конца и без окна; колбэк нужен только живому экрану
        val error = appScope.async {
            val error = AppDisable.set(app, packageName, disabled)
            if (error != null) toast(error)
            DataChanged.notifyChanged()
            error
        }
        lifecycleScope.launch { done(error.await() == null) }
    }

    override fun addWidget() {
        // Лаунчер заполняет в этом намерении id виджета, поэтому PendingIntent изменяемый и с явным пакетом
        val added = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_WIDGET_ADDED).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        AppWidgetManager.getInstance(this).requestPinAppWidget(BatteryWidget.component(this), null, added)
    }

    /** После добавления виджета уходим на главный экран: так лаунчер выходит из режима редактирования. */
    private val widgetAdded = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun runLinks(all: Boolean) {
        val app = applicationContext
        appScope.launch {
            val result = Links.run(app, all)
            if (all) Toast.makeText(app, result, Toast.LENGTH_LONG).show()
        }
    }

    private fun toast(value: String) = Toast.makeText(applicationContext, value, Toast.LENGTH_SHORT).show()

    private companion object {
        const val ACTION_WIDGET_ADDED = "com.notnex.foldhelper.WIDGET_ADDED"
    }
}
