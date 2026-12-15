package com.cocbot.companion

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Remembers every attack (where the troops went, how much of the base fell) so the next plans can learn from them. */
object Learner {
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "attacks.jsonl")

    @Synchronized
    fun record(ctx: Context, entries: List<Int>, viaAi: Boolean, reason: String, percent: Int?, gold: Int?, elixir: Int?) {
        try {
            val o = JSONObject()
            o.put("t", System.currentTimeMillis())
            o.put("entries", entries.joinToString(","))
            o.put("ai", viaAi)
            o.put("reason", reason)
            o.put("percent", percent ?: -1)
            o.put("gold", gold ?: -1)
            o.put("elixir", elixir ?: -1)
            file(ctx).appendText(o.toString() + "\n")
        } catch (_: Throwable) {
        }
    }

    /** The last attacks as short lines for the AI ("entries 1,3 -> 62%"). */
    @Synchronized
    fun summary(ctx: Context): String {
        val f = file(ctx)
        if (!f.exists()) return "none yet"
        val lines = f.readLines().takeLast(8)
        val out = ArrayList<String>()
        for (l in lines) {
            try {
                val o = JSONObject(l)
                val p = o.optInt("percent", -1)
                out.add("entries " + o.optString("entries") + " -> " + (if (p >= 0) "$p%" else "unknown"))
            } catch (_: Throwable) {
            }
        }
        return if (out.isEmpty()) "none yet" else out.joinToString("; ")
    }
}
