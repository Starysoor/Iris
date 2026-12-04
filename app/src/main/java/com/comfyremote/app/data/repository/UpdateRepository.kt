package com.comfyremote.app.data.repository

import android.app.Application
import android.content.SharedPreferences
import com.comfyremote.app.GhRelease
import com.comfyremote.app.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/** Release checking/downloading boundary used by the update feature and app bootstrap. */
class UpdateRepository(
    private val app: Application,
    prefs: SharedPreferences,
    private val fetchReleases: suspend () -> JSONArray = Updater::fetchReleases,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val settings = UpdateSettingsStore(prefs, currentVersion())
    val preferences = settings.settings
    private val _availableRelease = MutableStateFlow<GhRelease?>(null)
    val availableRelease = _availableRelease.asStateFlow()
    private val _startupNotice = MutableStateFlow<GhRelease?>(null)
    val startupNotice = _startupNotice.asStateFlow()

    private val requests = Mutex()
    private val checkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var inFlight: Deferred<JSONArray>? = null
    private var lastFeed: JSONArray? = null

    fun currentVersion(): String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
    }.getOrDefault("0")

    suspend fun checkAtStartup() {
        try {
            val feed = fetch(startup = true) ?: return
            val release = select(feed)
            if (preferences.value.automatic && release != null && !settings.wasAcknowledged(release.tag)) {
                _startupNotice.value = release
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Launch remains usable even if GitHub is unreachable or rate-limited.
        }
    }

    suspend fun checkManually(): GhRelease? = select(checkNotNull(fetch(startup = false))).also {
        if (it != null) acknowledge(it)
    }

    fun setAutomatic(enabled: Boolean) {
        settings.setAutomatic(enabled)
        if (!enabled) _startupNotice.value = null
    }

    fun setIncludePrereleases(enabled: Boolean) {
        settings.setIncludePrereleases(enabled)
        val release = lastFeed?.let(::select)
        if (_startupNotice.value?.tag != release?.tag) _startupNotice.value = null
    }

    fun acknowledge(release: GhRelease) {
        settings.acknowledge(release.tag)
        if (_startupNotice.value?.tag == release.tag) _startupNotice.value = null
    }

    private fun select(feed: JSONArray): GhRelease? {
        lastFeed = feed
        return Updater.selectRelease(feed, currentVersion(), preferences.value.includePrereleases)
            .also { _availableRelease.value = it }
    }

    private suspend fun fetch(startup: Boolean): JSONArray? {
        val request = requests.withLock {
            val now = clock()
            if (startup && !settings.startupCheckDue(now, TimeUnit.HOURS.toMillis(6))) return null
            inFlight?.takeUnless { it.isCompleted } ?: run {
                settings.markCheckStarted(now)
                checkScope.async { fetchReleases() }.also { inFlight = it }
            }
        }
        return request.await()
    }

    suspend fun download(
        release: GhRelease,
        onProgress: (Float) -> Unit,
    ): File {
        val dest = File(app.cacheDir, "update/comfyremote_${release.tag}.apk")
        Updater.download(release, dest, onProgress)
        return dest
    }

    fun install(apk: File) = Updater.installApk(app, apk)
}
