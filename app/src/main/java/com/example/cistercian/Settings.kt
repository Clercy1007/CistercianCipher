package com.example.cistercian

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Journal options that can be switched on in Tools, under Advanced Options. */
object Settings {
    private const val PREFS = "journal_settings"
    /** 0 = follow the system, 1 = light, 2 = dark. */
    var themeMode by mutableIntStateOf(0)
        private set

    fun initTheme(ctx: Context) { themeMode = p(ctx).getInt("theme", 0) }
    fun setTheme(ctx: Context, v: Int) {
        themeMode = v
        p(ctx).edit().putInt("theme", v).apply()
    }

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun advFiles(ctx: Context): Boolean = p(ctx).getBoolean("adv_files", false)
    fun setAdvFiles(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_files", v).apply()

    fun advShares(ctx: Context): Boolean = p(ctx).getBoolean("adv_shares", false)
    fun setAdvShares(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_shares", v).apply()
}
