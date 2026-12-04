package com.comfyremote.app.data.repository

import android.content.SharedPreferences
import com.comfyremote.app.Updater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class UpdatePreferences(val automatic: Boolean, val includePrereleases: Boolean)

/** Preferences and check history for public GitHub Releases. */
class UpdateSettingsStore(private val prefs: SharedPreferences, installedVersion: String) {
    private val _settings = MutableStateFlow(UpdatePreferences(
        automatic = prefs.getBoolean("automaticUpdates", true),
        includePrereleases = prefs.getBoolean("includePrereleaseUpdates", Updater.isPrerelease(installedVersion)),
    ))
    val settings = _settings.asStateFlow()

    fun setAutomatic(value: Boolean) {
        prefs.edit().putBoolean("automaticUpdates", value).apply()
        _settings.update { it.copy(automatic = value) }
    }

    fun setIncludePrereleases(value: Boolean) {
        prefs.edit().putBoolean("includePrereleaseUpdates", value).apply()
        _settings.update { it.copy(includePrereleases = value) }
    }

    internal fun markCheckStarted(now: Long) = prefs.edit().putLong("lastUpdateCheck", now).apply()

    internal fun startupCheckDue(now: Long, interval: Long): Boolean {
        val last = prefs.getLong("lastUpdateCheck", 0L)
        return settings.value.automatic && (last == 0L || now - last !in 0 until interval)
    }

    internal fun wasAcknowledged(tag: String): Boolean =
        tag in prefs.getStringSet("acknowledgedUpdateTags", emptySet()).orEmpty()

    internal fun acknowledge(tag: String) {
        val tags = prefs.getStringSet("acknowledgedUpdateTags", emptySet()).orEmpty() + tag
        prefs.edit().putStringSet("acknowledgedUpdateTags", tags).apply()
    }
}
