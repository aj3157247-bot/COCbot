package com.cocbot.companion

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * User-approved screen capture. The pictures stay on the phone. Clash of Clans runs in landscape, so the size of the
 * capture is checked every moment and the virtual display is resized when the screen turns.
 */
class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var curW = 0
    private var curH = 0
    private var density = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_STICKY
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "CocBot", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("CocBot فعال است")
            .setContentText("دریافت تصویر روی گوشی؛ چیزی ارسال نمی‌شود")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val code = intent?.getIntExtra("code", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java) else intent?.getParcelableExtra("data")
        if (code != Activity.RESULT_OK || data == null) {
            BotLog.e("اجازهٔ ضبط صفحه داده نشد")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            thread = HandlerThread("CocFrames").also { it.start() }
            handler = Handler(thread!!.looper)
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            // Android 14 wants the callback registered before the virtual display is created.
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, handler)
            val size = computeSize()
            curW = size[0]
            curH = size[1]
            density = resources.displayMetrics.densityDpi
            val r = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 2)
            r.setOnImageAvailableListener({ source -> onFrame(source) }, handler)
            reader = r
            display = projection?.createVirtualDisplay(
                "CocCapture", curW, curH, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
            )
            running = true
            BotLog.i("دریافت تصویر شروع شد (" + curW + "×" + curH + ")")
            handler?.postDelayed(watcher, 700L)
        } catch (e: Exception) {
            BotLog.e("شروع دریافت تصویر ناموفق بود: " + (e.message ?: e.javaClass.simpleName))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** The capture is at most 1000 pixels on its long side: enough for buttons and numbers, light for the phone. */
    private fun computeSize(): IntArray {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        var w = m.widthPixels
        var h = m.heightPixels
        val k = Math.min(1f, 1000f / Math.max(w, h))
        w = (Math.round(w * k) / 2) * 2
        h = (Math.round(h * k) / 2) * 2
        return intArrayOf(Math.max(w, 2), Math.max(h, 2))
    }

    private val watcher = object : Runnable {
        override fun run() {
            try {
                val s = computeSize()
                if (s[0] != curW || s[1] != curH) {
                    val old = reader
                    val r = ImageReader.newInstance(s[0], s[1], PixelFormat.RGBA_8888, 2)
                    r.setOnImageAvailableListener({ source -> onFrame(source) }, handler)
                    display?.resize(s[0], s[1], density)
                    display?.surface = r.surface
                    reader = r
                    old?.close()
                    curW = s[0]
                    curH = s[1]
                    BotLog.i("صفحه چرخید؛ اندازهٔ تصویر " + curW + "×" + curH)
                }
            } catch (e: Exception) {
                BotLog.e("تغییر اندازهٔ تصویر ناموفق: " + (e.message ?: ""))
            }
            handler?.postDelayed(this, 700L)
        }
    }

    private fun onFrame(source: ImageReader) {
        val image = try { source.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            val bmp = image.toBitmap()
            image.close()
            if (Config.record(this)) Recorder.maybeSave(this, bmp)
            FrameStore.put(bmp)
        } catch (e: Exception) {
            try { image.close() } catch (_: Exception) { }
        }
    }

    private fun Image.toBitmap(): Bitmap {
        val p = planes[0]
        val pixelStride = p.pixelStride
        val rowPadding = p.rowStride - pixelStride * width
        val wide = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
        wide.copyPixelsFromBuffer(p.buffer)
        if (rowPadding == 0) return wide
        val exact = Bitmap.createBitmap(wide, 0, 0, width, height)
        wide.recycle()
        return exact
    }

    override fun onDestroy() {
        running = false
        handler?.removeCallbacksAndMessages(null)
        try { display?.release() } catch (_: Exception) { }
        try { reader?.close() } catch (_: Exception) { }
        try { projection?.stop() } catch (_: Exception) { }
        thread?.quitSafely()
        projection = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.cocbot.companion.STOP"
        private const val CHANNEL = "cocbot"
        private const val NOTIFICATION_ID = 41
        @Volatile var running = false
    }
}
