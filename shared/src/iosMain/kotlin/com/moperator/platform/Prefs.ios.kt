package com.moperator.platform

import platform.Foundation.NSUserDefaults

actual class Prefs {
    private val defaults = NSUserDefaults.standardUserDefaults
    actual fun getBoolean(key: String, fallback: Boolean) =
        if (defaults.objectForKey(key) == null) fallback else defaults.boolForKey(key)
    actual fun putBoolean(key: String, value: Boolean) = defaults.setBool(value, key)
    actual fun getString(key: String, fallback: String?): String? = defaults.stringForKey(key) ?: fallback
    actual fun putString(key: String, value: String?) = if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
}
