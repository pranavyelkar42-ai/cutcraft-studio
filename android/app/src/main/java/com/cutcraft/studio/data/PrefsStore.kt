package com.cutcraft.studio.data

import android.content.Context

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("cutcraft_prefs", Context.MODE_PRIVATE)

    var pexelsKey: String
        get() = prefs.getString("pexels_key", "") ?: ""
        set(value) = prefs.edit().putString("pexels_key", value.trim()).apply()

    var geminiKey: String
        get() = prefs.getString("gemini_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_key", value.trim()).apply()

    var lastTopic: String
        get() = prefs.getString("last_topic", "Apollo 11 moon landing") ?: "Apollo 11 moon landing"
        set(value) = prefs.edit().putString("last_topic", value.trim()).apply()
}
