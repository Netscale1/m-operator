package com.moperator.platform

/** Small persistent settings (current project, first-run hints). */
expect class Prefs {
    fun getBoolean(key: String, fallback: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getString(key: String, fallback: String?): String?
    fun putString(key: String, value: String?)
}

