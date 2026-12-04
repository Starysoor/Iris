package com.comfyremote.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterVersionTest {
    @Test fun semverSortsBetaBuildsAndStableProperly() {
        assertTrue(Updater.compareVersions("v2.4.0-beta.3", "2.4.0-beta.2") > 0)
        assertTrue(Updater.compareVersions("v2.4.0-beta.10", "2.4.0-beta.9") > 0)
        assertTrue(Updater.compareVersions("v2.4.0-rc.1", "v2.4.0-beta.10") > 0)
        assertTrue(Updater.compareVersions("v2.4.0", "v2.4.0-rc.7") > 0)
        assertTrue(Updater.compareVersions("v2.3.2", "v2.4.0-beta.3") < 0)
        assertEquals(0, Updater.compareVersions("v2.4.0", "2.4.0"))
    }

    @Test fun releaseChannelDefaultsFollowTheInstalledVersionAndCanBeChanged() {
        val releases = JSONArray()
            .put(release("v2.4.0-beta.2", true))
            .put(release("v2.3.3", false))
            .put(release("v2.4.0-beta.10", true))
            .put(release("v2.9.0-beta.1", true, draft = true))
            .put(release("v2.9.1", false, apk = false))
        assertEquals("v2.4.0-beta.10", Updater.selectRelease(releases, "2.4.0-beta.2")?.tag)
        assertEquals("v2.3.3", Updater.selectRelease(releases, "2.3.2")?.tag)
        assertEquals("v2.4.0-beta.10", Updater.selectRelease(releases, "2.3.2", includePrerelease = true)?.tag)
        assertNull(Updater.selectRelease(releases, "2.4.0-beta.2", includePrerelease = false))
        assertNull(Updater.selectRelease(releases, "2.3.3"))
        assertNull(Updater.selectRelease(releases, "2.4.0-beta.10"))
        releases.put(release("v2.4.0", false))
        assertEquals("v2.4.0", Updater.selectRelease(releases, "2.4.0-beta.2", includePrerelease = false)?.tag)
        assertEquals("v2.4.0", Updater.selectRelease(releases, "2.4.0-beta.10")?.tag)
    }

    @Test fun stableChannelSkipsPrereleaseTagsAndUnusableAssets() {
        val unfinished = release("v3.0.0", false)
        unfinished.getJSONArray("assets").getJSONObject(0).put("state", "starter")
        val unrelatedApk = release("v3.1.0", false)
        unrelatedApk.getJSONArray("assets").getJSONObject(0).put("name", "Iris-debug.apk")
        val releases = JSONArray()
            .put(unfinished)
            .put(unrelatedApk)
            .put(release("v3.2.0-beta.1", false))
            .put(release("v2.4.1", false))
        assertEquals("v2.4.1", Updater.selectRelease(releases, "2.4.0")?.tag)
        assertTrue(Updater.selectRelease(releases, "2.4.0", includePrerelease = true)?.prerelease == true)
    }

    private fun release(tag: String, pre: Boolean, draft: Boolean = false, apk: Boolean = true): JSONObject {
        val assets = JSONArray()
        if (apk) {
            assets.put(JSONObject()
                .put("name", "Iris-$tag.apk")
                .put("url", "https://api.github.com/assets/10")
                .put("browser_download_url", "https://github.com/Starysoor/Iris/releases/download/$tag/Iris-$tag.apk")
                .put("size", 123))
        }
        return JSONObject().put("tag_name", tag).put("name", tag)
            .put("prerelease", pre).put("draft", draft).put("assets", assets)
    }
}
