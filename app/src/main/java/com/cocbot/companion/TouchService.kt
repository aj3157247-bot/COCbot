package com.cocbot.companion

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Performs the touches of the bot. Every position is a fraction (0..1) of the CURRENT screen, so it works in landscape
 * (Clash of Clans) and in portrait alike.
 */
class TouchService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        BotLog.i("سرویس لمس فعال شد")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private fun screen(): IntArray {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        return intArrayOf(m.widthPixels, m.heightPixels)
    }

    private fun run(path: Path, durationMs: Long): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var ok = false
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!accepted) return false
        latch.await(durationMs + 1500L, TimeUnit.MILLISECONDS)
        return ok
    }

    private fun doTap(fx: Float, fy: Float, holdMs: Long): Boolean {
        val s = screen()
        val x = (fx * s[0]).coerceIn(1f, s[0] - 1f)
        val y = (fy * s[1]).coerceIn(1f, s[1] - 1f)
        val p = Path()
        p.moveTo(x, y)
        return run(p, holdMs)
    }

    private fun doSwipe(fx1: Float, fy1: Float, fx2: Float, fy2: Float, durationMs: Long): Boolean {
        val s = screen()
        val p = Path()
        p.moveTo((fx1 * s[0]).coerceIn(1f, s[0] - 1f), (fy1 * s[1]).coerceIn(1f, s[1] - 1f))
        p.lineTo((fx2 * s[0]).coerceIn(1f, s[0] - 1f), (fy2 * s[1]).coerceIn(1f, s[1] - 1f))
        return run(p, durationMs)
    }

    companion object {
        @Volatile var instance: TouchService? = null

        fun connected(): Boolean = instance != null

        fun tap(fx: Float, fy: Float, holdMs: Long = 60L): Boolean = instance?.doTap(fx, fy, holdMs) ?: false
        fun tap(p: FloatArray, holdMs: Long = 60L): Boolean = tap(p[0], p[1], holdMs)

        fun swipe(fx1: Float, fy1: Float, fx2: Float, fy2: Float, durationMs: Long = 300L): Boolean =
            instance?.doSwipe(fx1, fy1, fx2, fy2, durationMs) ?: false

        fun back(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false
    }
}
