package com.notnex.foldhelper

import android.app.Activity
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
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Одна сессия «Рабочего стола»: дисплей-наложение Samsung зеркалится в окно службы спецвозможностей поверх экрана,
 * касания уходят в [DesktopService]. Состояние трогает только главный поток; binder-вызовы идут в Dispatchers.IO.
 */
object Desktop {
    private const val DPI = 200
    private const val ACCESSIBILITY_WAIT_MS = 5000L
    private const val BIND_WAIT_MS = 8000L

    private var active = false
    private var job: Job? = null
    private var activity: Activity? = null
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
    private var width = 0
    private var height = 0

    fun start(activity: Activity) {
        this.activity = activity
        if (active) return
        active = true
        val context = activity.applicationContext
        appContext = context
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
                width = bounds.width()
                height = bounds.height()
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
        job?.cancel()
        job = null
        displayListener?.let { displayManager?.unregisterDisplayListener(it) }
        displayListener = null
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
        if (list.none { ComponentName.unflattenFromString(it) == own }) {
            val written = SystemSettings.writeGuarded(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) {
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + own.flattenToString()).joinToString(":"))
            }
            if (!written) return false
        }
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
        // Буфер ровно размером рабочего стола: иначе зеркало вписывается в буфер старой ориентации с полями
        surfaceView.holder.setFixedSize(width, height)
        surfaceView.holder.addCallback(SurfaceCallback(sessionToken))
        surfaceView.setOnTouchListener { view, event -> forwardTouch(view, event) }

        val handle = TextView(accessibility).apply {
            text = "‹"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = 10 * density
            }
            contentDescription = context.getString(R.string.desktop_handle)
            setOnClickListener { stop() }
        }
        val frame = FrameLayout(accessibility).apply {
            addView(surfaceView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(handle, FrameLayout.LayoutParams((20 * density).toInt(), (72 * density).toInt(), Gravity.END or Gravity.CENTER_VERTICAL))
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
        root = frame
        manager.addView(frame, params)
        watchScreen(context)
    }

    private fun watchScreen(context: Context) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val display = manager.getDisplay(Display.DEFAULT_DISPLAY) ?: return
                val size = Point()
                @Suppress("DEPRECATION")
                display.getRealSize(size)
                if (size.x != width || size.y != height) {
                    toast(R.string.desktop_stopped_screen)
                    stop()
                }
            }
        }
        displayManager = manager
        displayListener = listener
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun forwardTouch(view: View, event: MotionEvent): Boolean {
        val bound = service ?: return true
        val copy = MotionEvent.obtain(event)
        if (view.width != width || view.height != height) {
            copy.transform(Matrix().apply { setScale(width / view.width.toFloat(), height / view.height.toFloat()) })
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
                    bound.start(width, height, DPI, surface, sessionToken)
                } catch (e: Exception) {
                    Log.e(TAG, "desktop: start call failed", e)
                    -100
                }
                withContext(Dispatchers.Main) {
                    if (!active) return@withContext
                    if (result < 0) {
                        toast(appContext?.getString(R.string.desktop_failed, result).orEmpty())
                        stop()
                    } else if (!holder.surface.isValid) {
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
