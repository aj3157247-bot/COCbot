package com.cocbot.companion

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore

/**
 * Saves a picture of the screen every few seconds into Downloads/CocBot, so real attacks can be studied later
 * (where the troops were put, how the base looked, how it ended). Nothing is uploaded.
 */
object Recorder {
    private const val EVERY_MS = 2500L
    private var lastAt = 0L
    private var session = 0L
    private var n = 0

    fun reset() {
        session = System.currentTimeMillis()
        n = 0
        lastAt = 0L
    }

    fun maybeSave(ctx: Context, bmp: Bitmap) {
        if (Build.VERSION.SDK_INT < 29) return
        val now = System.currentTimeMillis()
        if (now - lastAt < EVERY_MS) return
        lastAt = now
        if (session == 0L) reset()
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "coc_" + session + "_" + String.format("%05d", n) + ".jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/CocBot")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            n++
        } catch (_: Throwable) {
        }
    }

    fun saveLog(ctx: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "coc_log_" + System.currentTimeMillis() + ".txt")
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/CocBot")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(BotLog.all().toByteArray(Charsets.UTF_8)) }
        } catch (_: Throwable) {
        }
    }
}
