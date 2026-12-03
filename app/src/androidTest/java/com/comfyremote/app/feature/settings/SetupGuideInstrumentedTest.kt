package com.comfyremote.app.feature.settings

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.comfyremote.app.ComfyRemoteApp
import com.comfyremote.app.MainActivity
import com.comfyremote.app.R
import com.comfyremote.app.data.cloud.AutoDlModelRepository
import com.comfyremote.app.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SetupGuideInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val app = instrumentation.targetContext.applicationContext as ComfyRemoteApp

    @Test
    fun setupGuideOpensTheModelProviderAndSaveConfirmsTheKeyWasStored() {
        val id = AutoDlModelRepository.PROVIDER
        val base = AutoDlModelRepository.BASE
        val settings = app.container.cloudProviderSettingsStore
        val previous = settings.account(id, base)
        val previousVisibility = settings.providerEnabledOverride(id)
        val testKey = "guide-test-key"
        val activity = instrumentation.startActivitySync(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            instrumentation.runOnMainSync {
                settings.save(id, base, "", listOf("Qwen-Image"))
                settings.setProviderEnabled(id, false)
                app.container.navigationRequests.request(Routes.SETTINGS)
            }
            tap(R.string.guide_title, scroll = true)
            tap(R.string.guide_autodl_workflows)
            assertNotNull(awaitText(R.string.guide_open_token_console))
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            tap(R.string.guide_autodl_models)
            tap(R.string.guide_open_config)

            val keyInput = awaitNode { it.isEditable && it.isPassword }
            assertTrue(keyInput.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, testKey)
                },
            ))
            tap(R.string.guide_key_help, scroll = true)
            tap(R.string.guide_back_to_config)
            tap(R.string.action_save, scroll = true)
            assertNotNull(awaitText(R.string.cloud_provider_saved))
            assertEquals(testKey, settings.account(id, base).token)

            instrumentation.runOnMainSync { app.container.navigationRequests.request(Routes.SETUP_GUIDES) }
            tap(R.string.ai_help_title, scroll = true)
            assertNotNull(awaitText(R.string.ai_help_try_prompt_body, scroll = true))
            assertNotNull(awaitText(R.string.ai_help_review_result_body, scroll = true))
            for ((language, title) in listOf(Locale.ENGLISH to "Prompt skills", Locale.SIMPLIFIED_CHINESE to "提示词技能")) {
                val config = Configuration(app.resources.configuration).apply { setLocale(language) }
                assertEquals(title, app.createConfigurationContext(config).getString(R.string.ai_help_title))
            }
        } finally {
            instrumentation.runOnMainSync {
                activity.finish()
                settings.save(id, previous.baseUrl, previous.token, previous.models)
                if (previousVisibility == null) {
                    app.getSharedPreferences("comfyremote", 0).edit().remove("cloud_${id}_enabled").apply()
                } else {
                    settings.setProviderEnabled(id, previousVisibility)
                }
            }
        }
    }

    private fun tap(textId: Int, scroll: Boolean = false) {
        val node = awaitText(textId, scroll)
        var target: AccessibilityNodeInfo? = node
        while (target != null) {
            if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        val rect = Rect().also(node::getBoundsInScreen)
        val now = SystemClock.uptimeMillis()
        val x = rect.exactCenterX()
        val y = rect.exactCenterY()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, x, y, 0)
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun awaitText(textId: Int, scroll: Boolean = false): AccessibilityNodeInfo {
        val text = app.getString(textId)
        return awaitNode(scroll, text) { it.text?.toString() == text }
    }

    private fun awaitNode(
        scroll: Boolean = false,
        description: String = "API key field",
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 10_000
        var nextScroll = SystemClock.uptimeMillis() + 1_000
        while (SystemClock.uptimeMillis() < until) {
            val root = automation.rootInActiveWindow
            if (root != null) {
                findNode(root) { it.isVisibleToUser && matches(it) }?.let { return it }
                if (scroll && SystemClock.uptimeMillis() >= nextScroll) {
                    findNode(root) { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    nextScroll = SystemClock.uptimeMillis() + 550
                }
            }
            SystemClock.sleep(80)
        }
        throw AssertionError("Could not find $description")
    }

    private fun findNode(
        node: AccessibilityNodeInfo,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (matches(node)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findNode(child, matches)?.let { return it }
        }
        return null
    }
}
