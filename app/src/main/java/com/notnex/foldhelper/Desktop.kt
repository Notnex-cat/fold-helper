package com.notnex.foldhelper

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Одна сессия «Рабочего стола»: дисплей-наложение Samsung зеркалится в окно службы спецвозможностей поверх экрана,
 * касания уходят в [DesktopService]. Состояние трогает только главный поток; binder-вызовы идут в Dispatchers.IO.
 */
object Desktop {
    /** Плотность дисплея-наложения: постоянная, масштаб рабочего стола задаётся его разрешением. */
    private const val OVERLAY_DPI = 240
    private const val ACCESSIBILITY_WAIT_MS = 5000L
    private const val BIND_WAIT_MS = 8000L
    private const val LAPTOP_ON_ANGLE = 150f
    private const val LAPTOP_OFF_ANGLE = 165f
    private const val LAPTOP_HOLD_MS = 300L
    private const val REVEAL_TIMEOUT_MS = 2000L
    private const val LAYOUT_DELAY_MS = 1500L
    private const val REVEAL_SETTLE_MS = 300L
    private const val INNER_MAX_RATIO = 1.4f
    internal const val DEFAULT_ZOOM = 130
    internal const val MIN_ZOOM = 100
    internal const val MAX_ZOOM = 150 // выше лаунчер DeX обрезает подписи значков и прячет панель задач под «⋯»
    internal const val ZOOM_STEP = 10
    private const val ACCESSIBILITY_RETOGGLE_MS = 300L
    private const val IME_POLICY_LOCAL = 0

    private var active = false

    /** Идёт ли сессия: за этим следит плитка в шторке. */
    val running = MutableStateFlow(false)
    private var job: Job? = null
    private var activity: DesktopActivity? = null
    private var appContext: Context? = null
    @Volatile private var service: IDesktopService? = null
    private var args: Shizuku.UserServiceArgs? = null
    private var connection: ServiceConnection? = null

    /** Токен приложения для службы: пока он жив, дисплей-наложение существует. */
    private var token: Binder? = null
    private var windowManager: WindowManager? = null
    private var root: View? = null
    private var displayManager: DisplayManager? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    /** Размер экрана телефона (дисплея 0). */
    private var screenWidth = 0
    private var screenHeight = 0

    /** Размер дисплея-наложения в полном режиме: экран, делённый на масштаб; зеркало растягивает его на весь экран. */
    private var overlayWidth = 0
    private var overlayHeight = 0

    // Режим ноутбука: дисплей-наложение переключается между полным и вдвое более низким режимом
    private val handler = Handler(Looper.getMainLooper())
    private var overlayId = -1

    /** Фактический размер дисплея-наложения: касания пересчитываются по нему. */
    private var mirrorWidth = 0
    private var mirrorHeight = 0
    private var laptop = false
    private var pendingLaptop: Boolean? = null
    private var surfaceView: SurfaceView? = null
    private var panel: DesktopPanel? = null
    private var padGestures: TouchpadGestures? = null
    private var transition: DesktopTransition? = null
    private var recordWatch: Job? = null
    private var layoutJob: Job? = null
    private var rootParams: WindowManager.LayoutParams? = null

    /** Кнопка возврата, пока рабочий стол спрятан ради экрана телефона. */
    private var phoneButton: View? = null
    private var lastAngle: Float? = null

    /** Окно рабочего стола спрятано, на экране телефон: смена размера дисплея 0 сессию не останавливает. */
    private var phoneShown = false

    /** Идёт возврат рабочего стола: окно покажется, когда дисплей 0 снова альбомный (или по таймауту). */
    private var returning = false
    private val phoneHandler = Handler(Looper.getMainLooper())

    /** Телефон закрыт во время сессии: окно рабочего стола спрятано, на экране чёрная заглушка. */
    private var closed = false

    /** Телефон открыт после закрытия: окно рабочего стола ждёт прежнего размера дисплея 0. */
    private var reopening = false
    private var closedView: View? = null

    /** Касание, начатое при открытой панели, целиком гасится: оно закрыло панель и в рабочий стол не идёт. */
    private var swallowTouch = false
    private var area: View? = null
    private var laptopRow: DesktopLaptopRow? = null
    private var cursor: DesktopCursor? = null

    /** Нижняя половина занята клавиатурой и тачпадом. */
    private var laptopUi = false
    private var sensorManager: SensorManager? = null
    private var hingeListener: SensorEventListener? = null
    private var modeManager: WindowManager? = null
    private var modeView: View? = null
    private var modeParams: WindowManager.LayoutParams? = null
    private var fullModeId = 0
    private var halfModeId = 0

    /** Размер дисплея 0. */
    internal fun displaySize(context: Context): Point {
        val size = Point()
        @Suppress("DEPRECATION")
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(size)
        return size
    }

    /** Внутренний экран почти квадратный (2184×1968), внешний вытянутый (~2520×1080). */
    internal fun isInnerScreen(size: Point): Boolean {
        val shorter = minOf(size.x, size.y)
        return shorter > 0 && maxOf(size.x, size.y).toFloat() / shorter < INNER_MAX_RATIO
    }

    /** Рабочий стол только на внутреннем экране: на внешнем тост и закрытие подложки; true — сессию начинать нельзя. */
    internal fun rejectOuterScreen(activity: DesktopActivity): Boolean {
        if (isInnerScreen(displaySize(activity))) return false
        Toast.makeText(activity.applicationContext, R.string.desktop_open_phone, Toast.LENGTH_LONG).show()
        activity.finish()
        return true
    }

    fun start(activity: DesktopActivity) {
        if (!active && rejectOuterScreen(activity)) return
        this.activity = activity
        if (active) return
        active = true
        running.value = true
        val context = activity.applicationContext
        appContext = context
        // Остаток упавшей сессии: сначала вернуть выключенный show_ime_with_hard_keyboard
        DesktopLanguage.restoreSoftIme(context)
        job = appScope.launch {
            try {
                if (!ensureAccessibility(context)) {
                    toast(R.string.desktop_need_accessibility)
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    stop()
                    return@launch
                }
                val bound = bindService(context) ?: return@launch
                if (!active) return@launch
                service = bound
                val bounds = activity.windowManager.maximumWindowMetrics.bounds
                screenWidth = bounds.width()
                screenHeight = bounds.height()
                val zoom = prefs(context).getInt(Key.DESKTOP_ZOOM, DEFAULT_ZOOM).coerceIn(MIN_ZOOM, MAX_ZOOM)
                overlayWidth = even(screenWidth * 100f / zoom)
                overlayHeight = even(screenHeight * 100f / zoom)
                mirrorWidth = overlayWidth
                mirrorHeight = overlayHeight
                Log.i(TAG, "desktop: screen ${screenWidth}x$screenHeight zoom $zoom overlay ${overlayWidth}x$overlayHeight")
                showWindow(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShellUnavailable) {
                toast(e.message.orEmpty())
                stop()
            } catch (e: Exception) {
                Log.e(TAG, "desktop: start failed", e)
                toast(e.message.orEmpty())
                stop()
            }
        }
    }

    /** Идемпотентно: закрывает окно, останавливает службу и закрывает activity. Службу спецвозможностей не выключает. */
    fun stop() {
        if (!active) return
        active = false
        running.value = false
        appContext?.let { DesktopLanguage.restoreSoftIme(it) }
        job?.cancel()
        job = null
        displayListener?.let { displayManager?.unregisterDisplayListener(it) }
        displayListener = null
        hingeListener?.let { sensorManager?.unregisterListener(it) }
        hingeListener = null
        sensorManager = null
        handler.removeCallbacksAndMessages(null)
        modeView?.let {
            try {
                modeManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "desktop: remove mode window failed", e)
            }
        }
        modeView = null
        modeManager = null
        modeParams = null
        overlayId = -1
        laptop = false
        pendingLaptop = null
        surfaceView = null
        panel = null
        removePhoneButton()
        phoneHandler.removeCallbacksAndMessages(null)
        phoneShown = false
        returning = false
        closed = false
        reopening = false
        removeClosedWindow()
        rootParams = null
        lastAngle = null
        swallowTouch = false
        area = null
        laptopRow = null
        cursor = null
        laptopUi = false
        root?.let {
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "desktop: remove window failed", e)
            }
        }
        root = null
        windowManager = null
        val bound = service
        val boundArgs = args
        val boundConnection = connection
        service = null
        args = null
        connection = null
        token = null
        if (bound != null || boundArgs != null) {
            appScope.launch(Dispatchers.IO) {
                try {
                    bound?.stop()
                } catch (e: Exception) {
                    Log.w(TAG, "desktop: stop failed", e)
                }
                // Служба остановила запись при очистке: файл надо показать в галерее
                withContext(Dispatchers.Main) { appContext?.let { if (DesktopRecorder.recording.value) DesktopRecorder.stopped(it) } }
                if (boundArgs != null && boundConnection != null) {
                    try {
                        Shizuku.unbindUserService(boundArgs, boundConnection, true)
                    } catch (e: Exception) {
                        Log.w(TAG, "desktop: unbind failed", e)
                    }
                }
            }
        }
        activity?.finish()
        activity = null
        recordWatch?.cancel()
        recordWatch = null
        layoutJob?.cancel()
        layoutJob = null
        padGestures = null
        transition?.cancel()
        transition = null
    }

    /** Кнопка «Назад» в рабочий стол. */
    fun sendBack() {
        val bound = service ?: return
        appScope.launch(Dispatchers.IO) {
            val now = SystemClock.uptimeMillis()
            try {
                for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    val event = KeyEvent(
                        now, now, action, KeyEvent.KEYCODE_BACK, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
                    )
                    bound.injectKey(event)
                }
            } catch (e: DeadObjectException) {
                withContext(Dispatchers.Main) { stop() }
            }
        }
    }

    /** Включает свою службу спецвозможностей, если есть WRITE_SECURE_SETTINGS; false — не вышло. */
    private suspend fun ensureAccessibility(context: Context): Boolean {
        if (DesktopAccessibilityService.instance.value != null) return true
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return false
        val resolver = context.contentResolver
        val own = ComponentName(context, DesktopAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val list = enabled.split(':').filter { it.isNotEmpty() }
        val others = list.filter { ComponentName.unflattenFromString(it) != own }
        fun write(value: List<String>) = SystemSettings.writeGuarded(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value.joinToString(":"))
        }
        // Включена, но не подключена (так бывает после обновления приложения): перевключить
        if (others.size != list.size) {
            if (!write(others)) return false
            delay(ACCESSIBILITY_RETOGGLE_MS)
        }
        if (!write(others + own.flattenToString())) return false
        SystemSettings.writeGuarded(Settings.Secure.ACCESSIBILITY_ENABLED) {
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
        return withTimeoutOrNull(ACCESSIBILITY_WAIT_MS) { DesktopAccessibilityService.instance.filterNotNull().first() } != null
    }

    /** null — не подключились (причина уже показана и сессия остановлена). */
    private suspend fun bindService(context: Context): IDesktopService? {
        if (!Shell.awaitBinder()) throw ShellUnavailable(context.getString(R.string.shizuku_not_running))
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            throw ShellUnavailable(context.getString(R.string.shizuku_no_permission))
        }
        val connected = CompletableDeferred<IDesktopService>()
        val newConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                Log.i(TAG, "desktop: connected")
                connected.complete(IDesktopService.Stub.asInterface(binder))
            }

            // Служба погибла посреди сессии: рабочего стола больше нет
            override fun onServiceDisconnected(name: ComponentName) {
                if (connection === this) Handler(Looper.getMainLooper()).post { stop() }
            }
        }
        val newArgs = Shizuku.UserServiceArgs(ComponentName(context, DesktopService::class.java))
            .daemon(true)
            .processNameSuffix("desktop")
            .tag("desktop-${System.nanoTime()}")
            .version(context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt())
        // Поля заполняются до bind: stop() во время ожидания должен суметь отключить службу
        args = newArgs
        connection = newConnection
        Shizuku.bindUserService(newArgs, newConnection)
        return withTimeoutOrNull(BIND_WAIT_MS) { connected.await() }
            ?: throw ShellUnavailable(context.getString(R.string.shizuku_no_answer))
    }

    private fun showWindow(context: Context) {
        val accessibility = DesktopAccessibilityService.instance.value ?: run {
            toast(R.string.desktop_need_accessibility)
            stop()
            return
        }
        val manager = accessibility.getSystemService(WindowManager::class.java)
        val density = context.resources.displayMetrics.density
        val sessionToken = Binder()
        token = sessionToken

        val surfaceView = SurfaceView(accessibility)
        this.surfaceView = surfaceView
        // Буфер ровно размером рабочего стола: иначе зеркало вписывается в буфер старой ориентации с полями
        surfaceView.holder.setFixedSize(overlayWidth, overlayHeight)
        surfaceView.holder.addCallback(SurfaceCallback(sessionToken))
        surfaceView.setOnTouchListener { view, event -> forwardTouch(view, event) }

        val handle = TextView(accessibility).apply {
            text = "‹"
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = 10 * density
            }
            contentDescription = context.getString(R.string.desktop_handle)
        }
        // Во время записи ручка красная
        recordWatch?.cancel()
        recordWatch = appScope.launch {
            DesktopRecorder.recording.collect { recording ->
                (handle.background as? GradientDrawable)?.setColor(if (recording) 0xCCD32F2F.toInt() else 0x66000000)
            }
        }
        val panel = DesktopPanel(accessibility, panelHost)
        this.panel = panel
        handle.setOnClickListener {
            if (panel.visibility == View.VISIBLE) panel.visibility = View.GONE else panel.open()
        }
        val cursor = DesktopCursor(accessibility)
        cursor.setDisplaySize(overlayWidth, overlayHeight)
        // Палец идёт по экрану, курсор — по пикселям наложения: скорость на экране остаётся прежней
        cursor.pixelScale = overlayWidth.toFloat() / screenWidth
        this.cursor = cursor
        padGestures = TouchpadGestures(density, cursor, ::sendMotion)
        updateCursor()
        // Картинка рабочего стола с курсором, ручкой и панелью; в режиме ноутбука занимает верхнюю половину
        val area = FrameLayout(accessibility).apply {
            addView(surfaceView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(cursor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(handle, FrameLayout.LayoutParams((36 * density).toInt(), (72 * density).toInt(), Gravity.END or Gravity.CENTER_VERTICAL))
            addView(
                panel,
                // Высота по содержимому, но не больше видимой области: дальше панель прокручивается
                FrameLayout.LayoutParams((280 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL)
                    .apply {
                        marginEnd = (28 * density).toInt()
                        topMargin = (8 * density).toInt()
                        bottomMargin = (8 * density).toInt()
                    },
            )
        }
        this.area = area
        // Вне apply: внутри screenWidth/screenHeight означали бы размеры самого FrameLayout (ещё 0)
        val landscape = screenWidth > screenHeight
        val rowHeight = screenHeight / 2
        val frame = FrameLayout(accessibility).apply {
            isMotionEventSplittingEnabled = true
            // Непрозрачный фон обязателен: окно с SurfaceView иначе считается прозрачным везде,
            // где нет фона, и в режиме ноутбука сквозь клавиатуру видна подложка
            setBackgroundColor(Color.BLACK)
            addView(area, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP))
            if (landscape) {
                val row = DesktopLaptopRow(accessibility, cursor, ::sendReport, ::switchLanguage, ::sendMotion).apply { visibility = View.GONE }
                laptopRow = row
                addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight, Gravity.BOTTOM))
            }
        }
        laptopRow?.let { row ->
            transition = DesktopTransition(accessibility, frame, area, surfaceView, row, rowHeight) {
                updateCursor()
                if (laptopUi) cursor.center()
            }
        }
        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        windowManager = manager
        rootParams = params
        root = frame
        manager.addView(frame, params)
        watchScreen(context)
    }

    /** Что просит панель: остановка, экран телефона, закрытие приложений, режим ноутбука. */
    private val panelHost = object : DesktopPanelHost {
        override fun onStop() = stop()

        override fun onShowPhone(openFoldHelper: Boolean) = showPhone(openFoldHelper)

        override fun onCloseApps() {
            val bound = service ?: return
            appScope.launch(Dispatchers.IO) {
                try {
                    bound.closeAllApps()
                } catch (e: DeadObjectException) {
                    withContext(Dispatchers.Main) { stop() }
                } catch (e: Exception) {
                    Log.w(TAG, "desktop: close apps call failed", e)
                }
            }
        }

        override fun laptopMode(): String = laptopPref()

        override fun onCloseWindow() {
            service?.let { DesktopActions.closeActive(it, ::stop) }
        }

        override fun onToggleMaximize() {
            service?.let { DesktopActions.toggleMaximize(it, ::stop) }
        }

        override fun onRecord() {
            val context = appContext ?: return
            service?.let { DesktopActions.toggleRecording(context, it, ::stop) }
        }

        override fun onFlip() {
            appContext?.let { prefs(it).edit().putBoolean(Key.DESKTOP_FLIPPED, !prefs(it).getBoolean(Key.DESKTOP_FLIPPED, false)).apply() }
            activity?.applyOrientation()
        }

        override fun inputMode(): String = if (inputPad()) "pad" else "touch"

        override fun onInputMode(mode: String) {
            appContext?.let { prefs(it).edit().putString(Key.DESKTOP_INPUT, mode).apply() }
            updateCursor()
            if (mode == "pad" && !laptopUi) cursor?.center()
        }

        override fun onSaveLayout() {
            val context = appContext ?: return
            service?.let { DesktopActions.saveLayout(context, it, ::stop) }
        }

        override fun onCycleLaptop(): String {
            val next = when (laptopPref()) {
                "auto" -> "on"
                "on" -> "off"
                else -> "auto"
            }
            appContext?.let { prefs(it).edit().putString(Key.DESKTOP_LAPTOP, next).apply() }
            applyLaptopMode()
            return next
        }
    }

    private fun laptopPref(): String = appContext?.let { prefs(it).getString(Key.DESKTOP_LAPTOP, "auto") } ?: "auto"

    /** Прячет окно рабочего стола (сессия продолжается) и показывает кнопку возврата; касания идут телефону. */
    private fun showPhone(openFoldHelper: Boolean) {
        val frame = root ?: return
        val params = rootParams ?: return
        val accessibility = DesktopAccessibilityService.instance.value ?: return
        panel?.visibility = View.GONE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try {
            windowManager?.updateViewLayout(frame, params)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: hide window failed", e)
        }
        frame.visibility = View.GONE
        phoneShown = true
        addPhoneButton(accessibility)
        // Чёрная DesktopActivity под окном закрывает телефон: открываем поверх неё Fold Helper или домашний экран
        val intent = if (openFoldHelper) {
            Intent(accessibility, MainActivity::class.java)
        } else {
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        }
        launchOnPhone(accessibility, intent)
    }

    private fun launchOnPhone(accessibility: DesktopAccessibilityService, intent: Intent) {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        try {
            accessibility.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle())
        } catch (e: Exception) {
            Log.w(TAG, "desktop: launch on phone failed", e)
        }
    }

    private fun addPhoneButton(accessibility: DesktopAccessibilityService) {
        if (phoneButton != null) return
        val density = accessibility.resources.displayMetrics.density
        val button = TextView(accessibility).apply {
            text = "⌂"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xCC5B3F9E.toInt())
                cornerRadius = 10 * density
            }
            contentDescription = accessibility.getString(R.string.desktop_back_to_desktop)
            setOnClickListener { showDesktop() }
        }
        val params = WindowManager.LayoutParams(
            (40 * density).toInt(), (72 * density).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        try {
            accessibility.getSystemService(WindowManager::class.java).addView(button, params)
            phoneButton = button
        } catch (e: Exception) {
            Log.w(TAG, "desktop: phone button failed", e)
        }
    }

    private fun removePhoneButton() {
        val button = phoneButton ?: return
        phoneButton = null
        try {
            DesktopAccessibilityService.instance.value?.getSystemService(WindowManager::class.java)?.removeView(button)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: remove phone button failed", e)
        }
    }

    /**
     * Вернуть рабочий стол после «Показать экран телефона»: сначала подложка (DesktopActivity) снова выходит вперёд
     * и разворачивает дисплей в альбомную ориентацию, и только потом показывается окно, рассчитанное на этот размер.
     * Вызывается кнопкой ⌂ и самой DesktopActivity, если её открыли иначе (плитка, «Запустить»).
     */
    internal fun showDesktop() {
        if (!active || !phoneShown || returning) return
        val accessibility = DesktopAccessibilityService.instance.value ?: return
        returning = true
        launchOnPhone(accessibility, Intent(accessibility, DesktopActivity::class.java))
        if (isScreenSize()) {
            // Дисплей уже альбомный: события смены размера не будет
            phoneHandler.postDelayed(::revealDesktop, REVEAL_SETTLE_MS)
        } else {
            phoneHandler.postDelayed(::revealDesktop, REVEAL_TIMEOUT_MS)
        }
    }

    private fun isScreenSize(): Boolean {
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return size.x == screenWidth && size.y == screenHeight
    }

    private fun revealDesktop() {
        if (!returning) return
        returning = false
        phoneShown = false
        phoneHandler.removeCallbacksAndMessages(null)
        removePhoneButton()
        val frame = root ?: return
        val params = rootParams ?: return
        frame.visibility = View.VISIBLE
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            windowManager?.updateViewLayout(frame, params)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: show window failed", e)
        }
    }

    /** Телефон закрыли: окно рабочего стола прячется (как в showPhone), на экране чёрная заглушка с подсказкой. */
    private fun enterClosed() {
        val accessibility = DesktopAccessibilityService.instance.value ?: return
        closed = true
        reopening = false
        Log.i(TAG, "desktop: closed")
        phoneHandler.removeCallbacksAndMessages(null)
        handler.removeCallbacksAndMessages(null)
        pendingLaptop = null
        transition?.cancel()
        // Отмена перехода могла оставить ряд клавиатуры не в том состоянии
        laptopRow?.visibility = if (laptopUi) View.VISIBLE else View.GONE
        updateCursor()
        panel?.visibility = View.GONE
        val frame = root
        val params = rootParams
        if (frame != null && params != null) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try {
                windowManager?.updateViewLayout(frame, params)
            } catch (e: Exception) {
                Log.w(TAG, "desktop: hide window failed", e)
            }
            frame.visibility = View.GONE
        }
        addClosedWindow(accessibility)
        activity?.setClosed(true)
    }

    private fun addClosedWindow(accessibility: DesktopAccessibilityService) {
        if (closedView != null) return
        val label = TextView(accessibility).apply {
            setText(R.string.desktop_open_phone)
            setTextColor(Color.WHITE)
            textSize = 28f
            gravity = Gravity.CENTER
        }
        val view = FrameLayout(accessibility).apply {
            setBackgroundColor(Color.BLACK)
            addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        // Касаемое окно на весь экран поверх выреза и панелей: поглощает касания, пока телефон закрыт
        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        try {
            accessibility.getSystemService(WindowManager::class.java).addView(view, params)
            closedView = view
        } catch (e: Exception) {
            Log.w(TAG, "desktop: closed window failed", e)
        }
    }

    private fun removeClosedWindow() {
        val view = closedView ?: return
        closedView = null
        try {
            DesktopAccessibilityService.instance.value?.getSystemService(WindowManager::class.java)?.removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: remove closed window failed", e)
        }
    }

    /** Телефон открыли: заглушка уходит, окно рабочего стола ждёт прежнего размера дисплея 0 (не дольше REVEAL_TIMEOUT_MS). */
    private fun exitClosed() {
        closed = false
        reopening = true
        Log.i(TAG, "desktop: opened")
        removeClosedWindow()
        activity?.setClosed(false)
        phoneHandler.removeCallbacksAndMessages(null)
        if (isScreenSize()) phoneHandler.postDelayed({ tryReopen(timedOut = false) }, REVEAL_SETTLE_MS)
        phoneHandler.postDelayed({ tryReopen(timedOut = true) }, REVEAL_TIMEOUT_MS)
    }

    /** Размер дисплея 0 снова совпал — окно показывается; не совпал и время вышло — сессия останавливается. */
    private fun tryReopen(timedOut: Boolean) {
        if (!reopening) return
        if (!isScreenSize()) {
            if (timedOut) {
                reopening = false
                toast(R.string.desktop_stopped_screen)
                stop()
            }
            return
        }
        reopening = false
        phoneHandler.removeCallbacksAndMessages(null)
        val frame = root ?: return
        val params = rootParams ?: return
        frame.visibility = View.VISIBLE
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            windowManager?.updateViewLayout(frame, params)
        } catch (e: Exception) {
            Log.w(TAG, "desktop: show window failed", e)
        }
        // Запрос режима мог пропасть вместе с отменённым переходом: повторяем текущий, затем по углу шарнира
        modeParams?.let { params ->
            params.preferredDisplayModeId = if (laptop) halfModeId else fullModeId
            try {
                modeView?.let { modeManager?.updateViewLayout(it, params) }
            } catch (e: Exception) {
                Log.w(TAG, "desktop: mode request failed", e)
            }
        }
        applyLaptopMode()
    }

    private fun watchScreen(context: Context) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                if (displayId == overlayId) {
                    onOverlayChanged()
                    return
                }
                // Остановка только по дисплею 0: смена размера дисплея-наложения её не вызывает
                if (displayId != Display.DEFAULT_DISPLAY) return
                if (phoneShown) {
                    // Телефон на экране (портрет) сессию не останавливает; вернувшийся альбомный размер показывает окно
                    if (returning && isScreenSize()) revealDesktop()
                    return
                }
                val size = displaySize(context)
                // Закрыли телефон: внешний экран — сессия ждёт, а не останавливается
                if (!isInnerScreen(size)) {
                    if (!closed) enterClosed()
                    return
                }
                if (closed) {
                    exitClosed()
                    return
                }
                if (reopening) {
                    tryReopen(timedOut = false)
                    return
                }
                if (size.x != screenWidth || size.y != screenHeight) {
                    toast(R.string.desktop_stopped_screen)
                    stop()
                }
            }
        }
        displayManager = manager
        displayListener = listener
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    /** Чётное целое: размеры дисплея-наложения должны быть чётными. */
    private fun even(value: Float): Int = Math.round(value) and 1.inv()

    /** Дисплей-наложение создан: для альбомного рабочего стола включается слежение за шарниром. */
    private fun onStarted(id: Int) {
        overlayId = id
        if (screenWidth > screenHeight) setupLaptop()
        restoreWindows()
    }

    /** Запомненные окна открываются один раз за сессию: onStarted зовётся только при старте, не при возврате с экрана телефона. */
    private fun restoreWindows() {
        val context = appContext ?: return
        if (prefs(context).getString(Key.DESKTOP_LAYOUT, null) == null) return
        layoutJob?.cancel()
        layoutJob = appScope.launch {
            // Лаунчеру DeX нужно время подняться
            delay(LAYOUT_DELAY_MS)
            if (!active) return@launch
            service?.let { DesktopActions.restoreLayout(context, it, ::stop) }
        }
    }

    private fun setupLaptop() {
        val manager = displayManager ?: return
        val sensors = appContext?.getSystemService(SensorManager::class.java) ?: return
        val hinge = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)
        val display = manager.getDisplay(overlayId)
        val full = display?.supportedModes?.firstOrNull { it.physicalWidth == overlayWidth && it.physicalHeight == overlayHeight }
        val half = display?.supportedModes?.firstOrNull { it.physicalWidth == overlayWidth && it.physicalHeight == (overlayHeight / 2 and 1.inv()) }
        if (full == null || half == null) {
            Log.w(TAG, "desktop: laptop mode unavailable, modes=${display?.supportedModes?.toList()}")
            return
        }
        fullModeId = full.modeId
        halfModeId = half.modeId
        addModeWindow(display)
        // Принудительный режим ноутбука из настроек действует и без датчика
        applyLaptopMode()
        if (hinge == null) return
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) = onHingeAngle(event.values[0])
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        sensorManager = sensors
        hingeListener = listener
        sensors.registerListener(listener, hinge, SensorManager.SENSOR_DELAY_NORMAL)
    }

    /**
     * Окно 1×1 на дисплее-наложении с preferredDisplayModeId: так дисплей переключает режим, не пересоздаваясь.
     * Сначала окно-контекст, при отказе — обычный контекст дисплея.
     */
    private fun addModeWindow(display: Display) {
        val accessibility = DesktopAccessibilityService.instance.value ?: return
        val displayContext = accessibility.createDisplayContext(display)
        val contexts = listOf(
            { displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null) },
            { displayContext },
        )
        for (makeContext in contexts) {
            try {
                val context = makeContext()
                val manager = context.getSystemService(WindowManager::class.java)
                val view = View(context)
                val params = WindowManager.LayoutParams(
                    1, 1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply { preferredDisplayModeId = fullModeId }
                manager.addView(view, params)
                modeManager = manager
                modeView = view
                modeParams = params
                return
            } catch (e: Exception) {
                Log.w(TAG, "desktop: mode window failed", e)
            }
        }
    }

    /** Гистерезис по углу шарнира и удержание 400 мс: дребезг у границы режим не дёргает. */
    private fun onHingeAngle(angle: Float) {
        lastAngle = angle
        // Телефон закрыт: режим ноутбука не меняется, по открытии он применится по последнему углу
        if (closed) return
        // В режимах «Вкл» и «Выкл» датчик шарнира не нужен
        if (laptopPref() != "auto") return
        val target = when {
            angle <= LAPTOP_ON_ANGLE -> true
            angle >= LAPTOP_OFF_ANGLE -> false
            else -> pendingLaptop ?: laptop
        }
        if (target == laptop) {
            if (pendingLaptop != null) handler.removeCallbacksAndMessages(null)
            pendingLaptop = null
        } else if (pendingLaptop != target) {
            pendingLaptop = target
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({
                pendingLaptop = null
                applyLaptop(target, angle)
            }, LAPTOP_HOLD_MS)
        }
    }

    /** Применяет режим ноутбука из настроек сразу: «Вкл» и «Выкл» принудительно, «Авто» — по последнему углу шарнира. */
    private fun applyLaptopMode() {
        handler.removeCallbacksAndMessages(null)
        pendingLaptop = null
        when (laptopPref()) {
            "on" -> applyLaptop(true, Float.NaN)
            "off" -> applyLaptop(false, Float.NaN)
            else -> lastAngle?.let { angle ->
                when {
                    angle <= LAPTOP_ON_ANGLE -> applyLaptop(true, angle)
                    angle >= LAPTOP_OFF_ANGLE -> applyLaptop(false, angle)
                }
            }
        }
    }

    private fun applyLaptop(on: Boolean, angle: Float) {
        if (!active || laptop == on) return
        laptop = on
        Log.i(TAG, "desktop: laptop=$on angle=$angle")
        val view = modeView ?: return
        val params = modeParams ?: return
        val request: () -> Unit = {
            params.preferredDisplayModeId = if (on) halfModeId else fullModeId
            try {
                modeManager?.updateViewLayout(view, params)
            } catch (e: Exception) {
                Log.w(TAG, "desktop: mode request failed", e)
            }
        }
        // Окно спрятано ради экрана телефона — снимать нечего, переход без анимации
        val animated = transition
        if (animated == null || phoneShown || root?.visibility != View.VISIBLE) request() else animated.begin(on, request)
    }

    /** Дисплей-наложение сменил размер: зеркало, буфер, окно и клавиатура подстраиваются под него. */
    private fun onOverlayChanged() {
        val display = displayManager?.getDisplay(overlayId) ?: return
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        if (size.x == mirrorWidth && size.y == mirrorHeight) return
        mirrorWidth = size.x
        mirrorHeight = size.y
        Log.i(TAG, "desktop: overlay resized ${size.x}x${size.y}")
        val half = size.y < overlayHeight
        surfaceView?.holder?.setFixedSize(size.x, size.y)
        cursor?.setDisplaySize(size.x, size.y)
        val switched = half != laptopUi
        if (switched) setLaptopUi(half)
        transition?.overlayResized()
        val bound = service ?: return
        appScope.launch(Dispatchers.IO) {
            try {
                bound.resizeMirror(size.x, size.y)
                if (switched) {
                    bound.setImePolicy(IME_POLICY_LOCAL)
                    if (half) bound.keyboardOpen() else bound.keyboardClose()
                }
            } catch (e: DeadObjectException) {
                withContext(Dispatchers.Main) { stop() }
            } catch (e: Exception) {
                Log.w(TAG, "desktop: resize call failed", e)
            }
        }
    }

    /** Окно рабочего стола в режиме ноутбука: картинка сверху, внизу клавиатура с тачпадом, курсор в центре. */
    private fun setLaptopUi(on: Boolean) {
        laptopUi = on
        val area = area ?: return
        val params = area.layoutParams as FrameLayout.LayoutParams
        params.height = if (on) screenHeight / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        area.layoutParams = params
        // Ряд клавиатуры во время перехода двигает DesktopTransition
        if (transition?.active != true) laptopRow?.visibility = if (on) View.VISIBLE else View.GONE
        updateCursor()
        if (on) {
            cursor?.center()
            // Системная клавиатура на дисплее не всплывает; метка 🌐 — язык текущего подтипа
            appContext?.let { DesktopLanguage.suppressSoftIme(it) }
            showLanguage()
        } else {
            laptopRow?.keyboard?.reset()
            appContext?.let { DesktopLanguage.restoreSoftIme(it) }
        }
    }

    /** 🌐: следующий язык системной клавиатуры; раскладка нашей HID-клавиатуры идёт за ним. */
    private fun switchLanguage() {
        appContext?.let { DesktopLanguage.next(it) }
        showLanguage()
    }

    private fun showLanguage() {
        val label = appContext?.let { DesktopLanguage.label(it) } ?: return
        laptopRow?.keyboard?.setLanguage(label)
    }

    private fun inputPad(): Boolean = appContext?.let { prefs(it).getString(Key.DESKTOP_INPUT, "touch") } == "pad"

    /** Курсор виден в режиме ноутбука и когда вся картинка работает как тачпад. */
    private fun updateCursor() {
        cursor?.visibility = if (transition?.active != true && (laptopUi || inputPad())) View.VISIBLE else View.GONE
    }

    private fun sendMotion(event: MotionEvent) {
        try {
            service?.injectMotion(event)
        } catch (e: DeadObjectException) {
            stop()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: mouse failed", e)
        } finally {
            event.recycle()
        }
    }

    private fun sendReport(report: ByteArray) {
        try {
            service?.keyboardReport(report)
        } catch (e: DeadObjectException) {
            stop()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: key report failed", e)
        }
    }

    private fun forwardTouch(view: View, event: MotionEvent): Boolean {
        val bound = service ?: return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val shown = panel?.visibility == View.VISIBLE
            swallowTouch = shown
            if (shown) panel?.visibility = View.GONE
        }
        if (swallowTouch) return true
        // Pad: вся картинка — тачпад, пальцем по ней двигается курсор
        if (inputPad()) return padGestures?.onTouch(event) ?: true
        val copy = MotionEvent.obtain(event)
        if (view.width != mirrorWidth || view.height != mirrorHeight) {
            copy.transform(Matrix().apply { setScale(mirrorWidth / view.width.toFloat(), mirrorHeight / view.height.toFloat()) })
        }
        copy.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            bound.injectMotion(copy)
        } catch (e: DeadObjectException) {
            stop()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: touch failed", e)
        } finally {
            copy.recycle()
        }
        return true
    }

    private fun toast(message: Int) = appContext?.let { toast(it.getString(message)) }

    private fun toast(message: String) {
        appContext?.let { Toast.makeText(it, message, Toast.LENGTH_LONG).show() }
    }

    /** Первая поверхность запускает сессию в службе, следующие (окно скрывали и вернули) только подменяют зеркалу surface. */
    private class SurfaceCallback(private val sessionToken: Binder) : SurfaceHolder.Callback {
        private var started = false

        override fun surfaceCreated(holder: SurfaceHolder) {
            val bound = service ?: return
            if (started) {
                try {
                    bound.setSurface(holder.surface)
                } catch (e: Exception) {
                    Log.w(TAG, "desktop: setSurface failed", e)
                }
                return
            }
            started = true
            val surface = holder.surface
            appScope.launch(Dispatchers.IO) {
                val result = try {
                    bound.start(overlayWidth, overlayHeight, OVERLAY_DPI, surface, sessionToken)
                } catch (e: Exception) {
                    Log.e(TAG, "desktop: start call failed", e)
                    -100
                }
                withContext(Dispatchers.Main) {
                    if (!active) return@withContext
                    if (result < 0) {
                        toast(appContext?.getString(R.string.desktop_failed, result).orEmpty())
                        stop()
                    } else {
                        onStarted(result)
                        if (holder.surface.isValid) return@withContext
                        // Пока шёл start, окно успели скрыть: зеркало создано на уже мёртвой поверхности
                        try {
                            bound.setSurface(null)
                        } catch (e: Exception) {
                            Log.w(TAG, "desktop: setSurface failed", e)
                        }
                    }
                }
            }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        // Синхронно: после возврата из колбэка поверхность уже нельзя трогать
        override fun surfaceDestroyed(holder: SurfaceHolder) {
            val bound = service ?: return
            if (!started) return
            try {
                bound.setSurface(null)
            } catch (e: Exception) {
                Log.w(TAG, "desktop: setSurface(null) failed", e)
            }
        }
    }
}
