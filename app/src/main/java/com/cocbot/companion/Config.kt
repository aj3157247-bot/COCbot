package com.cocbot.companion

import android.content.Context

/** The settings of the farming loop, kept in the phone's preferences. */
object Config {
    private const val PREFS = "coc_cfg"
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getInt(ctx: Context, key: String, def: Int): Int = p(ctx).getInt(key, def)
    fun setInt(ctx: Context, key: String, v: Int) = p(ctx).edit().putInt(key, v).apply()

    // Names of the settings (and their defaults).
    const val MIN_GOLD = "minGold"
    const val MIN_ELIXIR = "minElixir"
    const val MIN_DARK = "minDark"
    const val MAX_SKIPS = "maxSkips"
    const val TAPS_PER_TROOP = "tapsPerTroop"
    const val TAP_GAP_MS = "tapGapMs"
    const val MAX_BATTLE_SEC = "maxBattleSec"
    const val RECORD = "record"

    fun minGold(ctx: Context) = getInt(ctx, MIN_GOLD, 300000)
    fun minElixir(ctx: Context) = getInt(ctx, MIN_ELIXIR, 300000)
    fun minDark(ctx: Context) = getInt(ctx, MIN_DARK, 0)
    fun maxSkips(ctx: Context) = getInt(ctx, MAX_SKIPS, 60)
    fun tapsPerTroop(ctx: Context) = getInt(ctx, TAPS_PER_TROOP, 12)
    fun tapGapMs(ctx: Context) = getInt(ctx, TAP_GAP_MS, 110)
    fun maxBattleSec(ctx: Context) = getInt(ctx, MAX_BATTLE_SEC, 170)
    fun record(ctx: Context) = getInt(ctx, RECORD, 0) == 1
}
