package com.cocbot.companion

import android.content.Context
import android.graphics.Bitmap

/**
 * Decides where to attack. With the AI on, a model that can see the picture looks at the base and chooses among the
 * entry points the user taught (deploy_1..deploy_6); choosing from a menu is much more reliable than asking a model for
 * exact pixel positions. Without the AI (or when it fails) every entry point is used in turn.
 */
object Planner {
    class Plan(val attack: Boolean, val entries: List<Int>, val reason: String, val viaAi: Boolean)

    private fun label(dx: Float, dy: Float): String {
        // dy grows downward on the screen
        val a = Math.toDegrees(Math.atan2((-dy).toDouble(), dx.toDouble()))
        val s = ((a + 360.0 + 22.5) % 360.0 / 45.0).toInt()
        return when (s) {
            0 -> "right"
            1 -> "top-right"
            2 -> "top"
            3 -> "top-left"
            4 -> "left"
            5 -> "bottom-left"
            6 -> "bottom"
            else -> "bottom-right"
        }
    }

    fun plan(ctx: Context, frame: Bitmap?): Plan {
        val pts = (1..6).mapNotNull { i -> Templates.point("deploy_$i")?.let { Pair(i, it) } }
        val all = pts.map { it.first }
        val fallback = Plan(true, all, "همهٔ نقطه‌ها", false)
        if (!Llm.enabled(ctx) || frame == null || pts.size < 2) return fallback
        var cx = 0f
        var cy = 0f
        for (p in pts) { cx += p.second[0]; cy += p.second[1] }
        cx /= pts.size
        cy /= pts.size
        val menu = pts.joinToString("; ") { p -> p.first.toString() + ": " + label(p.second[0] - cx, p.second[1] - cy) }
        val prompt = "You are an expert Clash of Clans attack planner. The image is a screenshot of an enemy village at the " +
            "scouting screen, before the attack. I can drop troops only at these numbered entry points (their direction on " +
            "the screen): " + menu + ". Choose the entry points that give the highest destruction with a farming army that " +
            "wants to take storages and collectors. Prefer the side where the outer buildings are weakest and the Town Hall " +
            "and storages are nearest to the edge; avoid sides covered by many defenses (Cannons, Archer Towers, Mortars, " +
            "Air Defenses, Inferno Towers, Eagle Artillery, X-Bows, Wizard Towers). Use 1 to 3 entry points that are next to " +
            "each other. Set attack=false only if the base is clearly too strong or has no reachable storages. " +
            "Results of my last attacks (entry points -> destruction): " + Learner.summary(ctx) + ". " +
            "Reply with ONLY this JSON: {\"attack\": true, \"entries\": [numbers], \"reason\": \"one short Persian sentence\"}"
        val out = Llm.jsonOf(Llm.ask(ctx, prompt, frame))
        if (out == null) {
            BotLog.e("هوش مصنوعی جواب نداد؛ همهٔ نقطه‌ها")
            return fallback
        }
        val arr = out.optJSONArray("entries")
        val chosen = ArrayList<Int>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val n = arr.optInt(i, -1)
                if (n in all && n !in chosen) chosen.add(n)
            }
        }
        val reason = out.optString("reason", "")
        BotLog.i("هوش مصنوعی (" + Llm.lastModel + "): " + (if (out.optBoolean("attack", true)) "حمله" else "رد کن") + " " + chosen + " " + reason)
        return Plan(out.optBoolean("attack", true), if (chosen.isEmpty()) all else chosen, reason, true)
    }
}
