package com.menglimi.xingyuan

import android.content.SharedPreferences

fun SharedPreferences.stringCompat(key: String, fallback: String = ""): String {
    val value = runCatching { all[key] }.getOrNull() ?: return fallback
    return when (value) {
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> fallback
    }
}

fun SharedPreferences.intCompat(key: String, fallback: Int = 0): Int {
    val value = runCatching { all[key] }.getOrNull() ?: return fallback
    return when (value) {
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull() ?: fallback
        is Boolean -> if (value) 1 else 0
        else -> fallback
    }
}

fun SharedPreferences.booleanCompat(key: String, fallback: Boolean = false): Boolean {
    val value = runCatching { all[key] }.getOrNull() ?: return fallback
    return when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> when (value.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> fallback
        }
        else -> fallback
    }
}
