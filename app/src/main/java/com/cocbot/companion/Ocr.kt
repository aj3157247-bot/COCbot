package com.cocbot.companion

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/** Reads a number (loot) from an area of the screen, on the phone. */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** A private enlarged copy of the area; call inside FrameStore.use, read it outside (reading takes a moment). */
    fun cropOf(frame: Bitmap, rect: FloatArray): Bitmap? {
        return try {
            val x = (rect[0] * frame.width).toInt().coerceIn(0, frame.width - 2)
            val y = (rect[1] * frame.height).toInt().coerceIn(0, frame.height - 2)
            val w = (rect[2] * frame.width).toInt().coerceIn(4, frame.width - x)
            val h = (rect[3] * frame.height).toInt().coerceIn(4, frame.height - y)
            val c = Bitmap.createBitmap(frame, x, y, w, h)
            val k = if (w * 3 <= 3000) 3 else 1
            if (k == 1) c else Bitmap.createScaledBitmap(c, w * k, h * k, true)
        } catch (_: Throwable) {
            null
        }
    }

    fun readNumber(crop: Bitmap): Int? {
        return try {
            val res = Tasks.await(recognizer.process(InputImage.fromBitmap(crop, 0)), 4, TimeUnit.SECONDS)
            val digits = res.text.filter { it.isDigit() }
            if (digits.isEmpty() || digits.length > 9) null else digits.toIntOrNull()
        } catch (_: Throwable) {
            null
        }
    }
}
