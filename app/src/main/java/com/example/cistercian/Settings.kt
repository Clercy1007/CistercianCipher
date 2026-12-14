package com.example.cistercian

import android.content.Context

/** Journal options that can be switched on in Tools, under Advanced Options. */
object Settings {
    private const val PREFS = "journal_settings"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun advFiles(ctx: Context): Boolean = p(ctx).getBoolean("adv_files", false)
    fun setAdvFiles(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_files", v).apply()

    fun advShares(ctx: Context): Boolean = p(ctx).getBoolean("adv_shares", false)
    fun setAdvShares(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_shares", v).apply()
}
