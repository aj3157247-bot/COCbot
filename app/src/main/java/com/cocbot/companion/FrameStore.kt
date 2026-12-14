package com.cocbot.companion

import android.graphics.Bitmap

/** The newest picture of the screen, shared between the capture service and the bot. */
object FrameStore {
    private val lock = Any()
    private var latest: Bitmap? = null
    @Volatile var updatedAt = 0L
        private set

    fun put(bmp: Bitmap) {
        synchronized(lock) {
            val old = latest
            latest = bmp
            updatedAt = System.currentTimeMillis()
            if (old != null && old !== bmp && !old.isRecycled) old.recycle()
        }
    }

    /** Runs [block] with the newest picture (not recycled while the block runs). Null when there is no picture yet. */
    fun <T> use(block: (Bitmap) -> T): T? {
        synchronized(lock) {
            val b = latest ?: return null
            if (b.isRecycled) return null
            return block(b)
        }
    }

    /** A private copy of the newest picture (for the screen that teaches templates). */
    fun copy(): Bitmap? {
        synchronized(lock) {
            val b = latest ?: return null
            if (b.isRecycled) return null
            return b.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    fun age(): Long = if (updatedAt == 0L) Long.MAX_VALUE else System.currentTimeMillis() - updatedAt
}
