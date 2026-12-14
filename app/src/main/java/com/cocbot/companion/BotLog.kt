package com.cocbot.companion

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** A short log shown on the screen and saved with the recording. */
object BotLog {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Volatile var version = 0
        private set

    @Synchronized
    private fun add(prefix: String, msg: String) {
        val line = fmt.format(Date()) + " " + prefix + msg
        lines.addLast(line)
        while (lines.size > 300) lines.removeFirst()
        version++
        Log.d("CocBot", line)
    }

    fun i(msg: String) = add("", msg)
    fun e(msg: String) = add("⚠ ", msg)

    @Synchronized
    fun last(n: Int): List<String> {
        val all = lines.toList()
        return if (all.size <= n) all else all.subList(all.size - n, all.size)
    }

    @Synchronized
    fun all(): String = lines.joinToString("\n")
}
