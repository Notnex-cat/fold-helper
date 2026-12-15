package com.notnex.foldhelper

import android.content.Context
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.util.Log
import android.view.Surface
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Запись экрана рабочего стола, сторона приложения: путь файла, состояние и сканирование результата. */
object DesktopRecorder {
    /** Идёт ли запись: за этим следят панель и ручка. */
    val recording = MutableStateFlow(false)
    private var path: String? = null

    fun newPath(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "/sdcard/Movies/Fold Helper/Desktop_$stamp.mp4"
    }

    fun started(file: String) {
        path = file
        recording.value = true
    }

    /** Запись остановлена (или сессия закрыта): файл попадает в галерею. */
    fun stopped(context: Context) {
        val file = path
        path = null
        recording.value = false
        if (file == null) return
        MediaScannerConnection.scanFile(context, arrayOf(file), null, null)
        Toast.makeText(context, context.getString(R.string.desktop_record_saved), Toast.LENGTH_LONG).show()
    }
}

/**
 * Запись экрана в shell-процессе: зеркало дисплея-наложения в кодек H.264, дренаж в MP4. screenrecord не годится:
 * его --display-id принимает только физические дисплеи.
 */
class ScreenRecording {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var mirror: VirtualDisplay? = null
    private var drainer: Thread? = null
    private var path: String? = null

    @Volatile private var muxerStarted = false
    @Volatile private var frames = 0

    /** 0 — запись пошла; -1 нет дисплея, -2 не создалось зеркало, -3 не запустился кодек или muxer. */
    @Synchronized
    fun start(displayId: Int, width: Int, height: Int, path: String): Int {
        stop()
        if (displayId < 0) return -1
        // Кодеку нужны размеры, кратные 16
        val w = width / 16 * 16
        val h = height / 16 * 16
        if (w <= 0 || h <= 0) return -1
        try {
            File(path).parentFile?.mkdirs()
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec = encoder
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = encoder.createInputSurface()
            muxer = MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            encoder.start()
            try {
                // Тем же вызовом, что и зеркало рабочего стола; размер остаётся прежним при смене режима наложения
                mirror = Class.forName("android.hardware.display.DisplayManager")
                    .getMethod(
                        "createVirtualDisplay",
                        String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Surface::class.java,
                    )
                    .invoke(null, "FoldHelperRecord", w, h, displayId, input) as VirtualDisplay
            } catch (e: Exception) {
                Log.e(TAG, "desktop: record mirror failed", e)
                release()
                return -2
            }
            this.path = path
            frames = 0
            muxerStarted = false
            drainer = thread(isDaemon = true) { drain(encoder) }
            Log.i(TAG, "desktop: recording started ${w}x$h -> $path")
            return 0
        } catch (e: Exception) {
            Log.e(TAG, "desktop: recording start failed", e)
            release()
            return -3
        }
    }

    @Synchronized
    fun stop() {
        val encoder = codec ?: return
        val file = path
        try {
            encoder.signalEndOfInputStream()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: end of input failed", e)
        }
        // Дренаж сам выходит на EOS; ждём его не дольше 3 с
        drainer?.join(3000)
        drainer = null
        release()
        Log.i(TAG, "desktop: recording saved $file ($frames frames)")
    }

    /** Снимает зеркало, кодек и muxer; безопасно вызывать при любом состоянии. */
    private fun release() {
        try {
            mirror?.release()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: record mirror release failed", e)
        }
        mirror = null
        try {
            codec?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: codec stop failed", e)
        }
        try {
            codec?.release()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: codec release failed", e)
        }
        codec = null
        try {
            if (muxerStarted) muxer?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: muxer stop failed", e)
        }
        try {
            muxer?.release()
        } catch (e: Exception) {
            Log.w(TAG, "desktop: muxer release failed", e)
        }
        muxer = null
        muxerStarted = false
        path = null
    }

    /** Поток дренажа: выходные буферы кодека в muxer до флага конца потока. */
    private fun drain(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var track = -1
        try {
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = muxer ?: break
                        track = out.addTrack(encoder.outputFormat)
                        out.start()
                        muxerStarted = true
                    }
                    index >= 0 -> {
                        val buffer = encoder.getOutputBuffer(index)
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (buffer != null && !config && info.size > 0 && muxerStarted) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer?.writeSampleData(track, buffer, info)
                            frames++
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } catch (e: Exception) {
            // Кодек остановлен или освобождён
            Log.w(TAG, "desktop: record drain ended", e)
        }
    }

    private companion object {
        const val BIT_RATE = 10_000_000
        const val FPS = 30
    }
}
