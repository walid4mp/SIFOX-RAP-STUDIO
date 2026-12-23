package com.sifox.rapstudio

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** User preferences kept in SharedPreferences. */
class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var language: String
        get() = sp.getString("lang", null) ?: if (Locale.getDefault().language == "fr") "fr" else "ar"
        set(v) { sp.edit().putString("lang", v).commit() }          // synchronous: the activity restarts right after
    /** Measured round-trip in frames, or -1 to use the driver's estimate. */
    var measuredLatency: Int
        get() = sp.getInt("latency", -1)
        set(v) { sp.edit().putInt("latency", v).apply() }
    var nudgeMs: Int
        get() = sp.getInt("nudge", 0)
        set(v) { sp.edit().putInt("nudge", v).apply() }
    var countIn: Int
        get() = sp.getInt("countIn", 1)
        set(v) { sp.edit().putInt("countIn", v).apply() }
    var inputGain: Float
        get() = sp.getFloat("inputGain", 0f)
        set(v) { sp.edit().putFloat("inputGain", v).apply() }
    var monitorFx: Boolean
        get() = sp.getBoolean("monitorFx", true)
        set(v) { sp.edit().putBoolean("monitorFx", v).apply() }
    var snap: Boolean
        get() = sp.getBoolean("snap", true)
        set(v) { sp.edit().putBoolean("snap", v).apply() }

    fun localized(base: Context): Context {
        val c = Configuration(base.resources.configuration); val l = Locale.forLanguageTag(if (language == "ar") "ar-DZ-u-nu-latn" else language)
        c.setLocale(l); c.setLayoutDirection(l)
        return base.createConfigurationContext(c)
    }
}
