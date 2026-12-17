package com.example.cistercian

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Journal options that can be switched on in Tools, under Advanced Options. */
object Settings {
    private const val PREFS = "journal_settings"
    /** 0 = follow the system, 1 = light, 2 = dark. */
    var themeMode by mutableIntStateOf(0)
        private set

    val THEME_NAMES = listOf("Follow the system", "Light", "Dark", "White", "Black", "OLED black", "Midnight", "Sage")

    /** Which camera the video log recorder starts with: true for the front (selfie) camera. */
    var videoFront by mutableStateOf(true)
        private set
    fun setVideoFront(ctx: Context, v: Boolean) { videoFront = v; p(ctx).edit().putBoolean("video_front", v).apply() }

    /** The mode new entries start in; it is shown first in the row of mode buttons. */
    var defaultMode by mutableStateOf(Mode.VISIBLE)
        private set
    fun setDefaultMode(ctx: Context, m: Mode) { defaultMode = m; p(ctx).edit().putString("default_mode", m.name).apply() }

    /** Page background and text colors chosen by the user; 0 means the theme's own. */
    var themeBg by mutableIntStateOf(0)
        private set
    var themeFont by mutableIntStateOf(0)
        private set
    fun setThemeBg(ctx: Context, v: Int) { themeBg = v; p(ctx).edit().putInt("theme_bg", v).apply() }
    fun setThemeFont(ctx: Context, v: Int) { themeFont = v; p(ctx).edit().putInt("theme_font", v).apply() }

    /** Custom colors as ARGB ints; 0 means the built-in color. */
    var mainColor by mutableIntStateOf(0)
        private set
    var accentColor by mutableIntStateOf(0)
        private set

    /** Video log background: 0 none, 1 color, 2 blur, 3 picture. */
    var bgType by mutableIntStateOf(0)
        private set
    var bgColor by mutableIntStateOf(0xFF3E6B9E.toInt())
        private set
    var bgPicture by mutableStateOf("")
        private set

    /** How a background picture fits the frame: 0 fill (crop), 1 whole picture, 2 fit width, 3 fit height, 4 stretch. */
    var bgFit by mutableIntStateOf(0)
        private set

    /** Background replacement quality, 0 Fast to 3 Maximum. */
    var bgQuality by mutableIntStateOf(1)
        private set

    /** Save a quick version first, then improve it step by step up to the chosen quality. */
    var progressive by mutableStateOf(false)
        private set
    fun setProgressive(ctx: Context, v: Boolean) { progressive = v; p(ctx).edit().putBoolean("progressive", v).apply() }
    fun setBgQuality(ctx: Context, v: Int) { bgQuality = v; p(ctx).edit().putInt("bg_quality", v).apply() }

    val LOCK_OPTIONS = listOf(
        "Immediately" to 0L,
        "After 30 seconds" to 30_000L,
        "After 1 minute" to 60_000L,
        "After 5 minutes" to 300_000L,
        "After 15 minutes" to 900_000L
    )

    /** How long the journal stays open after you leave the app. */
    var lockOption by mutableIntStateOf(2)
        private set
    val lockDelayMs: Long get() = LOCK_OPTIONS[lockOption.coerceIn(0, LOCK_OPTIONS.lastIndex)].second
    fun setLockOption(ctx: Context, v: Int) { lockOption = v; p(ctx).edit().putInt("lock_option", v).apply() }
    fun setBgFit(ctx: Context, v: Int) { bgFit = v; p(ctx).edit().putInt("bg_fit", v).apply() }

    /** Keep the unedited video log next to the background-replaced one. Off means only the replaced version is saved. */
    var keepOriginal by mutableStateOf(true)
        private set

    fun setKeepOriginal(ctx: Context, v: Boolean) { keepOriginal = v; p(ctx).edit().putBoolean("keep_original", v).apply() }

    fun initTheme(ctx: Context) {
        val q = p(ctx)
        themeMode = q.getInt("theme", 0)
        themeBg = q.getInt("theme_bg", 0)
        videoFront = q.getBoolean("video_front", true)
        themeFont = q.getInt("theme_font", 0)
        defaultMode = runCatching { Mode.valueOf(q.getString("default_mode", "VISIBLE") ?: "VISIBLE") }.getOrDefault(Mode.VISIBLE)
        keepOriginal = q.getBoolean("keep_original", true)
        mainColor = q.getInt("main_color", 0)
        accentColor = q.getInt("accent_color", 0)
        bgType = q.getInt("bg_type", 0)
        bgFit = q.getInt("bg_fit", 0)
        bgQuality = q.getInt("bg_quality", 1)
        progressive = q.getBoolean("progressive", false)
        lockOption = q.getInt("lock_option", 2)
        bgColor = q.getInt("bg_color", 0xFF3E6B9E.toInt())
        bgPicture = q.getString("bg_picture", "") ?: ""
    }

    fun setMainColor(ctx: Context, v: Int) { mainColor = v; p(ctx).edit().putInt("main_color", v).apply() }
    fun setAccentColor(ctx: Context, v: Int) { accentColor = v; p(ctx).edit().putInt("accent_color", v).apply() }
    fun resetColors(ctx: Context) {
        mainColor = 0
        accentColor = 0
        themeBg = 0
        themeFont = 0
        p(ctx).edit().remove("main_color").remove("accent_color").remove("theme_bg").remove("theme_font").apply()
    }
    fun setBgType(ctx: Context, v: Int) { bgType = v; p(ctx).edit().putInt("bg_type", v).apply() }
    fun setBgColor(ctx: Context, v: Int) { bgColor = v; p(ctx).edit().putInt("bg_color", v).apply() }
    fun setBgPicture(ctx: Context, path: String) { bgPicture = path; p(ctx).edit().putString("bg_picture", path).apply() }
    fun setTheme(ctx: Context, v: Int) {
        themeMode = v
        p(ctx).edit().putInt("theme", v).apply()
    }

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun advFiles(ctx: Context): Boolean = p(ctx).getBoolean("adv_files", false)
    fun setAdvFiles(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_files", v).apply()

    fun advShares(ctx: Context): Boolean = p(ctx).getBoolean("adv_shares", false)
    fun setAdvShares(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("adv_shares", v).apply()

    /** Every setting as JSON, for the settings file. The background picture path is left out: it only exists on this phone. */
    fun exportJson(ctx: Context): org.json.JSONObject {
        val o = org.json.JSONObject()
        for ((k, v) in p(ctx).all) {
            if (k == "bg_picture") continue
            when (v) {
                is Int -> o.put(k, org.json.JSONArray().put("i").put(v))
                is Boolean -> o.put(k, org.json.JSONArray().put("b").put(v))
                is String -> o.put(k, org.json.JSONArray().put("s").put(v))
                is Long -> o.put(k, org.json.JSONArray().put("l").put(v))
                else -> {}
            }
        }
        return o
    }

    /** Applies a settings file's contents and reloads everything. Returns how many settings were applied. */
    fun importJson(ctx: Context, o: org.json.JSONObject): Int {
        val e = p(ctx).edit()
        var n = 0
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "bg_picture") continue
            val a = o.optJSONArray(k) ?: continue
            when (a.optString(0)) {
                "i" -> e.putInt(k, a.getInt(1))
                "b" -> e.putBoolean(k, a.getBoolean(1))
                "s" -> e.putString(k, a.getString(1))
                "l" -> e.putLong(k, a.getLong(1))
                else -> continue
            }
            n++
        }
        e.apply()
        initTheme(ctx)
        return n
    }
}
