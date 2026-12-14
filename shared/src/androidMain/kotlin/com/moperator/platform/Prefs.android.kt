package com.moperator.platform

import android.content.Context

actual class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("mo", Context.MODE_PRIVATE)
    actual fun getBoolean(key: String, fallback: Boolean) = prefs.getBoolean(key, fallback)
    actual fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    actual fun getString(key: String, fallback: String?): String? = prefs.getString(key, fallback)
    actual fun putString(key: String, value: String?) = prefs.edit().putString(key, value).apply()
}
