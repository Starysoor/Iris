package com.comfyremote.app.feature.generate

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.comfyremote.app.ComfyRemoteApp
import com.comfyremote.app.FieldKind
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.MainActivity
import com.comfyremote.app.PromptField
import com.comfyremote.app.R
import com.comfyremote.app.data.generation.GenerationPhase
import com.comfyremote.app.data.repository.DraftTransfer
import com.comfyremote.app.data.repository.AccentPalette
import com.comfyremote.app.data.repository.AppearancePreset
import com.comfyremote.app.data.repository.AppearanceSettings
import com.comfyremote.app.data.repository.GlassStrength
import com.comfyremote.app.data.repository.MotionStrength
import com.comfyremote.app.data.repository.UpdateRepository
import com.comfyremote.app.navigation.Routes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class DailyInteractionsInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val app = instrumentation.targetContext.applicationContext as ComfyRemoteApp
    private val container = app.container

    @Test
    fun launcherAndVersionUseTheSameBrandInChineseAndEnglish() {
        for (locale in listOf(Locale.SIMPLIFIED_CHINESE, Locale.US)) {
            val localized = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(locale) })
            assertEquals("Iris", localized.getString(app.applicationInfo.labelRes))
            assertEquals("Iris", localized.getString(R.string.app_name))
            assertTrue(localized.getString(R.string.settings_version_value, "2.4.0").startsWith("Iris "))
        }
    }

    @Test
    fun onlyUntouchedPromptClearsWhenEditingStarts() = withWorkflow { fixture ->
        val initial = awaitNode("editable workflow default") { it.isEditable && it.text?.toString() == DEFAULT_PROMPT }
        tap(bounds(initial))
        awaitNode("cleared prompt ready for typing") { it.isEditable && it.isFocused && it.text?.toString() != DEFAULT_PROMPT }
        awaitCondition("software keyboard shown for the prompt") { keyboardVisible(fixture.activity) }
        back()
        awaitCondition("keyboard dismissed while keeping the prompt") { !keyboardVisible(fixture.activity) }
        awaitLabel(fixture.name)
        awaitNode("empty prompt after focus left") { it.isEditable && it.text?.toString() != DEFAULT_PROMPT }
        tap(awaitLabel(R.string.action_back))
        awaitCondition("form closed") { nodes().none { it.text?.toString() == fixture.name } }
        navigate(Routes.generate(fixture.workflow, fixture.name))
        awaitLabel(fixture.name)
        val empty = awaitNode("explicit empty prompt after reopening") { it.isEditable && it.text?.toString() != DEFAULT_PROMPT }
        empty.replaceText(DEFAULT_PROMPT)
        val edited = awaitNode("authored prompt identical to the workflow value") { it.isEditable && it.text?.toString() == DEFAULT_PROMPT }
        tap(bounds(edited))
        awaitNode("authored prompt after tap") { it.isEditable && it.isFocused && it.text?.toString() == DEFAULT_PROMPT }
        tap(awaitLabel(R.string.action_back))
        awaitCondition("saved form closed") { nodes().none { it.text?.toString() == fixture.name } }
        navigate(Routes.generate(fixture.workflow, fixture.name))
        tap(awaitNode("authored prompt after reopening") { it.isEditable && it.text?.toString() == DEFAULT_PROMPT })
        awaitNode("restored prompt preserved") { it.isEditable && it.isFocused && it.text?.toString() == DEFAULT_PROMPT }
        tap(awaitLabel(R.string.action_back))
        awaitCondition("saved form closed again") { nodes().none { it.text?.toString() == fixture.name } }

        container.draftTransferRepository.put(DraftTransfer(
            workflowPath = fixture.workflow,
            workflowName = fixture.name,
            values = emptyMap(),
            randomSeed = true,
            sourceFields = listOf(PromptField("3:text", "3", "text", "Prompt", FieldKind.TEXT, DEFAULT_PROMPT, multiline = true)),
        ))
        navigate(Routes.generate(fixture.workflow, fixture.name))
        tap(awaitNode("prompt from result reuse") { it.isEditable && it.text?.toString() == DEFAULT_PROMPT })
        awaitNode("reused prompt preserved") { it.isEditable && it.isFocused && it.text?.toString() == DEFAULT_PROMPT }
        tap(awaitLabel(R.string.gen_defaults))
        awaitNode("restored default") { it.isEditable && it.text?.toString() == DEFAULT_PROMPT }
        tap(awaitLabel(R.string.gen_model_info))
        assertTrue(awaitLabel(R.string.gen_model_info).isVisibleToUser)
        back()
    }

    @Test
    fun referenceToMockGenerationToResultViewer() = withWorkflow { (name, workflow, sourceId, reference, mock) ->
        tap(awaitLabel(R.string.gen_add_reference_image, scroll = true))
        if (container.historyRepository.items.value.isEmpty()) awaitLabel(R.string.gen_no_result_images)
        tap(awaitLabel(R.string.gen_gallery))
        awaitCondition("system gallery") {
            automation.rootInActiveWindow?.packageName?.let { it != app.packageName } == true
        }
        back()
        assertEquals(0, mock.uploads.get())
        tap(awaitLabel(R.string.gen_add_reference_image, scroll = true))
        val filter = IntentFilter(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("image/*")
        }
        val album = instrumentation.addMonitor(filter, Instrumentation.ActivityResult(
            Activity.RESULT_OK, Intent().setData(Uri.fromFile(reference)),
        ), true)
        try {
            tap(awaitLabel(R.string.gen_gallery))
            awaitLabel(R.string.gen_image_added)
            assertEquals(1, album.hits)
        } finally {
            instrumentation.removeMonitor(album)
        }

        container.historyRepository.add(HistoryItem(
            sourceId, workflow, "Mock reference", System.currentTimeMillis(),
            emptyMap(), randomSeed = true, images = listOf(reference.path), summary = "",
        ))
        tap(awaitLabel(R.string.gen_add_reference_image, scroll = true))
        tap(awaitLabel("Mock reference"))
        awaitCondition("second slot upload") { mock.uploads.get() == 2 }
        tap(awaitLabel(R.string.gen_repick_image, scroll = true))
        awaitLabel(R.string.gen_gallery)
        back()
        assertEquals(2, mock.uploads.get())

        val generate = bounds(awaitLabel(R.string.gen_generate))
        tap(generate)
        tap(generate)
        awaitCondition("one generation request reached Mock ComfyUI") { mock.submissions.get() == 1 }
        awaitQueued(workflow)
        assertEquals(1, mock.submissions.get())
        val submitted = requireNotNull(mock.prompt)
        assertEquals("ref-1.png", submitted.getJSONObject("1").getJSONObject("inputs").getString("image"))
        assertEquals("ref-2.png", submitted.getJSONObject("2").getJSONObject("inputs").getString("image"))
        mock.startExecution()
        awaitLabel(R.string.gen_generating)
        navigate(Routes.TASKS)
        awaitLabel(R.string.nav_tasks)
        val wide = app.resources.configuration.run { screenWidthDp >= 840 * fontScale.coerceIn(1f, 1.18f) }
        if (wide) awaitLabel(R.string.tasks_choose_detail)
        tap(awaitLabel(name, scroll = true))
        val detail = bounds(awaitLabel(R.string.tasks_detail_title))
        if (wide) awaitNode("task retained in the list beside details") {
            it.text?.toString() == name && bounds(it).right < detail.left
        }
        back()
        if (wide) awaitLabel(R.string.tasks_choose_detail)
        else awaitLabel(R.string.nav_tasks)
        back()
        awaitLabel(R.string.gen_generating)
        assertFalse(nodes().any { it.text?.toString()?.matches(Regex("\\d+%")) == true })
        mock.historyUnavailable = true
        awaitLabel(R.string.tasks_connection_lost)
        assertEquals(1, mock.submissions.get())
        assertTrue(container.generationManager.tasks.value.any { it.request.workflowPath == workflow && it.trackingInterrupted && it.isActive })
        mock.historyUnavailable = false
        mock.stage = LocalGenerationMock.Stage.SUCCESS
        val view = awaitLabel(R.string.gen_view_results)
        assertFalse(nodes().any { it.text?.toString() == app.getString(R.string.gen_use_this_image) })
        tap(view)
        viewerPage(1)
        awaitLabel(R.string.gen_use_this_image)
        swipeLeft()
        viewerPage(2)
        awaitLabel(R.string.gen_use_this_image)
        doubleTapViewer()
        swipeLeft()
        viewerPage(2)
        doubleTapViewer()
        swipeLeft()
        viewerPage(3)
        back()
        awaitLabel(R.string.gen_view_results)

        mock.stage = LocalGenerationMock.Stage.FAILURE
        tap(awaitLabel(R.string.gen_rerun))
        awaitLabel("Mock generation failed")
        mock.stage = LocalGenerationMock.Stage.QUEUED
        tap(awaitLabel(R.string.action_retry))
        awaitQueued(workflow)
        tap(awaitLabel(R.string.gen_cancel_generation))
        awaitLabel(R.string.phase_cancelled)
        assertEquals(3, mock.submissions.get())
        assertEquals(1, mock.queueDeletes.get())
    }

    @Test
    fun historyBatchOpensDirectlyAndRestoresTheFilteredGrid() = withWorkflow { (name, workflow, batchId, _, mock) ->
        val now = System.currentTimeMillis()
        listOf(Color.CYAN, Color.MAGENTA, Color.BLUE).forEachIndexed { index, color ->
            val result = File.createTempFile("iris-batch-", ".png", app.cacheDir).apply { writeBytes(png(color)) }
            container.historyRepository.add(HistoryItem(
                "$batchId-$index", workflow, name, now - index, emptyMap(), randomSeed = true,
                images = listOf(result.path), summary = "", batchId = batchId, batchIndex = index + 1, favorite = index == 0,
            ))
        }
        navigate(Routes.HISTORY)
        awaitNode("history search") { it.isEditable }.replaceText(name)
        awaitNode("applied search") { it.isEditable && it.text?.toString() == name }
        tap(awaitLabel(R.string.history_favorites))
        awaitCondition("only the favorite is visible") { nodes().count { it.contentDescription?.toString() == name } == 1 }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(350)
        val tile = awaitNode("result thumbnail") { it.contentDescription?.toString() == name }
        val before = bounds(tile)
        val navigationTop = bounds(awaitLabel(R.string.nav_tasks)).top
        val grid = automation.takeScreenshot()
        try {
            tap(tile)
            SystemClock.sleep(400)
            viewerPage(1)
            assertTrue("Photo actions sit above the main navigation", bounds(awaitLabel(R.string.action_save)).bottom < navigationTop)
            val outside = outsideViewerImage()
            val viewer = automation.takeScreenshot()
            try {
                val beforePixel = grid.getPixel(outside.x, outside.y)
                val previewPixel = viewer.getPixel(outside.x, outside.y)
                assertTrue("The softly blurred grid remains visible outside the image",
                    previewPixel != Color.BLACK && colorDistance(beforePixel, previewPixel) < 95)
            } finally {
                viewer.recycle()
            }
        } finally {
            grid.recycle()
        }
        swipeLeft()
        viewerPage(2)
        awaitLabel(R.string.gen_use_this_image)
        doubleTapViewer()
        swipeLeft()
        viewerPage(2)
        doubleTapViewer()
        swipeLeft()
        viewerPage(3)
        back()
        assertEquals(before, bounds(awaitNode("same result thumbnail") { it.contentDescription?.toString() == name }))
        assertEquals(name, awaitNode("saved filter") { it.isEditable && it.text?.toString() == name }.text.toString())
        assertEquals(1, nodes().count { it.contentDescription?.toString() == name })
        tap(awaitLabel(R.string.history_favorites))

        val secondTile = awaitNode("second result thumbnail") { it.contentDescription?.toString() == name && bounds(it) != before }
        val secondBefore = bounds(secondTile)
        tap(secondTile)
        SystemClock.sleep(400)
        viewerPage(2)
        val outside = outsideViewerImage()
        tap(Rect(outside.x, outside.y, outside.x, outside.y))
        awaitNode("same second result after outside tap") { it.contentDescription?.toString() == name && bounds(it) == secondBefore }

        tap(awaitNode("result thumbnail") { it.contentDescription?.toString() == name })
        tap(awaitLabel(R.string.gen_use_this_image))
        awaitLabel(R.string.gen_choose_image_input)
        tap(awaitNode("last-frame target") { it.text?.toString()?.startsWith("Last frame") == true })
        awaitCondition("result reused in the chosen slot") { mock.uploads.get() == 1 }
    }

    @Test
    fun appearancePresetsPreviewAndKeepIndependentOverrides() = withWorkflow { fixture ->
        val image = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 640f, 320f, intArrayOf(
                Color.rgb(23, 28, 63), Color.rgb(39, 165, 176), Color.rgb(243, 190, 145), Color.WHITE,
            ), null, Shader.TileMode.CLAMP)
        }
        Canvas(image).apply {
            drawRect(0f, 0f, 640f, 320f, paint)
            paint.shader = null
            paint.color = Color.argb(92, 17, 24, 53)
            for (offset in -8..18) drawLine(offset * 35f, 0f, offset * 35f + 280f, 320f, paint)
            paint.color = Color.argb(53, 255, 255, 255)
            drawCircle(436f, 120f, 87f, paint)
        }
        fixture.reference.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        container.historyRepository.add(HistoryItem(
            fixture.sourceId, fixture.workflow, "Appearance sample", System.currentTimeMillis(), emptyMap(),
            randomSeed = true, images = listOf(fixture.reference.path), summary = "",
        ))
        val store = container.appSettingsStore
        instrumentation.runOnMainSync { store.update { it.copy(themeMode = "light", appearance = AppearanceSettings()) } }
        navigate(Routes.APP_SETTINGS)
        awaitLabel(R.string.appearance_live_preview, scroll = true)
        saveAppearanceEvidence("light-classic")
        tap(awaitLabel(R.string.appearance_liquid, scroll = true))
        awaitCondition("liquid preset enabled") { store.load().appearance.glass == GlassStrength.STANDARD }
        saveAppearanceEvidence("light-liquid")
        instrumentation.runOnMainSync { store.update { it.copy(themeMode = "dark") } }
        saveAppearanceEvidence("dark-liquid")
        instrumentation.runOnMainSync { store.update { it.copy(appearance = AppearanceSettings()) } }
        saveAppearanceEvidence("dark-classic")
        tap(awaitLabel(R.string.appearance_liquid, scroll = true))
        tap(awaitLabel(R.string.appearance_teal, scroll = true))
        tap(awaitLabel(R.string.appearance_soft, scroll = true))
        val selected = store.load()
        assertEquals("dark", selected.themeMode)
        assertEquals(AppearancePreset.LIQUID, selected.appearance.preset)
        assertEquals(AccentPalette.TEAL, selected.appearance.accent)
        assertEquals(GlassStrength.STANDARD, selected.appearance.glass)
        assertEquals(MotionStrength.SOFT, selected.appearance.motion)
        instrumentation.runOnMainSync {
            store.update { it.copy(appearance = it.appearance.copy(opacityPercent = 96, glassBlurDp = 0, previewBlurDp = 7)) }
        }
        assertEquals(selected.appearance.copy(opacityPercent = 96, glassBlurDp = 0, previewBlurDp = 7), store.load().appearance)
        tap(awaitLabel(R.string.appearance_restore_preset, scroll = true))
        awaitCondition("liquid preset restored") { store.load().appearance == AppearanceSettings.forPreset(AppearancePreset.LIQUID) }
        tap(awaitLabel(R.string.appearance_restore_default, scroll = true))
        awaitCondition("appearance defaults restored") { store.load().appearance == AppearanceSettings() }
        assertEquals("dark", store.load().themeMode)
        assertEquals(0, fixture.mock.submissions.get())
    }

    @Test
    fun projectActionsOpenTheirDestinationAndResumeTheMostRecentShot() = withWorkflow { fixture ->
        val project = requireNotNull(container.projectStore.create("Iris QA project", ""))
        try {
            requireNotNull(container.projectStore.addShot(project.id, "Earlier shot"))
            SystemClock.sleep(20)
            val next = requireNotNull(container.projectStore.addShot(project.id, "Continue this shot"))
            val video = File(app.filesDir, "qa-preview-landscape.mp4")
            assertTrue(video.isFile)
            listOf("Project reference" to fixture.reference, "Project clip" to video).forEachIndexed { index, (name, file) ->
                container.historyRepository.add(HistoryItem(
                    "${fixture.sourceId}-project-$index", fixture.workflow, name, System.currentTimeMillis(),
                    emptyMap(), randomSeed = true, images = listOf(file.path), summary = "",
                ))
            }
            navigate(Routes.HISTORY)
            tap(awaitNode("Project reference thumbnail", scroll = true) { it.contentDescription?.toString() == "Project reference" })
            awaitLabel(R.string.action_save)
            tap(awaitLabel(R.string.action_more))
            tap(awaitLabel(R.string.history_add_to_project))
            tap(awaitLabel(project.title))
            tap(awaitLabel(R.string.studio_history_as_asset))
            tap(awaitLabel(R.string.reference_role_auto))
            tap(awaitLabel(R.string.history_open_project_assets))
            awaitLabel(R.string.proj_assets_title)
            assertEquals(1, container.projectStore.project(project.id)?.assets?.size)
            back()
            tap(awaitNode("Project clip thumbnail", scroll = true) { it.contentDescription?.toString() == "Project clip" })
            awaitLabel(R.string.action_save)
            tap(awaitLabel(R.string.action_more))
            tap(awaitLabel(R.string.history_add_to_project))
            tap(awaitLabel(project.title))
            tap(awaitLabel(R.string.studio_history_as_timeline))
            tap(awaitLabel(R.string.history_open_project_timeline))
            awaitLabel(R.string.proj_timeline_title)
            navigate(Routes.PROJECTS)
            awaitLabel(R.string.project_most_recent, scroll = true)
            tap(awaitLabel(app.getString(R.string.project_continue_shot, 2), scroll = true))
            awaitLabel(project.title)
            awaitLabel(next.prompt, scroll = true)
            assertEquals(0, fixture.mock.submissions.get())
        } finally {
            container.projectStore.delete(project.id)
        }
    }

    private fun saveAppearanceEvidence(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(780)
        instrumentation.waitForIdleSync()
        val screen = automation.takeScreenshot() ?: return
        try {
            File(app.filesDir, "qa-appearance-$name.png").outputStream().use {
                screen.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            screen.recycle()
        }
    }

    @Test
    fun portraitAndLandscapeMediaHaveAnAnchoredPreview() = withWorkflow { fixture ->
        val now = System.currentTimeMillis()
        val portraitImage = File(app.cacheDir, "${fixture.sourceId}-portrait.png").apply {
            writeBytes(png(Color.CYAN, width = 120, height = 160))
        }
        val media = listOf(
            "Portrait photo" to portraitImage,
            "Landscape video" to File(app.filesDir, "qa-preview-landscape.mp4"),
            "Portrait video" to File(app.filesDir, "qa-preview-portrait.mp4"),
        )
        try {
            media.forEachIndexed { index, (label, file) ->
                assertTrue("Missing preview fixture ${file.name}", file.isFile)
                container.historyRepository.add(HistoryItem(
                    "${fixture.sourceId}-media-$index", fixture.workflow, label, now - index, emptyMap(),
                    randomSeed = true, images = listOf(file.path), summary = "",
                ))
            }
            navigate(Routes.HISTORY)
            fun portraitTile() = awaitNode("portrait thumbnail", scroll = true) {
                it.contentDescription?.toString() == "Portrait photo"
            }
            val photo = portraitTile()
            val photoPosition = bounds(photo)
            tap(photo)
            awaitLabel(R.string.action_save)
            dragViewerBy(52)
            awaitLabel(R.string.action_save)
            doubleTapViewer()
            dragViewerBy(160)
            awaitLabel(R.string.action_save)
            doubleTapViewer()
            dragViewerBy(160)
            assertEquals(photoPosition, bounds(portraitTile()))
            tap(portraitTile())
            back()
            assertEquals(photoPosition, bounds(portraitTile()))

            for ((label, aspect) in listOf("Landscape video" to 16f / 9f, "Portrait video" to 9f / 16f)) {
                val tile = awaitNode(label, scroll = true) { it.contentDescription?.toString() == label }
                val original = bounds(tile)
                tap(tile)
                tap(awaitLabel(R.string.gen_video_pause))
                awaitLabel(R.string.gen_video_play)
                val seek = awaitLabel(R.string.gen_video_seek)
                assertTrue(seek.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 0.5f) }))
                val seeked = awaitNode("seeked video") {
                    it.contentDescription?.toString() == app.getString(R.string.gen_video_seek) &&
                        (it.rangeInfo?.current ?: 0f) > 0.35f
                }
                val track = bounds(seeked)
                swipe(track.exactCenterX(), track.exactCenterY(), track.width() * 0.22f, 0f)
                awaitLabel(R.string.action_save)
                if (aspect > 1f) back() else {
                    val outside = outsideViewerImage(aspect)
                    tap(Rect(outside.x, outside.y, outside.x, outside.y))
                }
                assertEquals(original, bounds(awaitNode("returned to $label") { it.contentDescription?.toString() == label }))
                assertFalse(nodes().any { it.contentDescription?.toString() == app.getString(R.string.gen_video_play) })
            }
        } finally {
            portraitImage.delete()
        }
    }

    @Test
    fun localCatalogReloadsOnReturnAndWhenAFileDisappears() = withWorkflow { fixture ->
        val workflow = fixture.workflow
        val mock = fixture.mock
        val future = "New-workflow-${fixture.sourceId.take(8)}"
        mock.workflowFiles = listOf(workflow)
        navigate(Routes.CREATE)
        awaitLabel(workflow.removeSuffix(".json"), scroll = true)
        navigate(Routes.HISTORY)
        awaitLabel(R.string.history_search)
        mock.workflowFiles = listOf(workflow, "$future.json")
        back()
        tap(awaitLabel(future, scroll = true))
        awaitLabel(R.string.gen_model_info)
        back()
        awaitLabel(future, scroll = true)
        mock.missingWorkflowFiles = setOf("$future.json")
        tap(awaitLabel(future, scroll = true))
        awaitLabel(app.getString(R.string.wf_missing_file, future))
        awaitCondition("catalog reloaded after the 404") {
            val requests = mock.requests.toList()
            val open = requests.indexOfLast { it.startsWith("GET /userdata/") && it.endsWith("$future.json") }
            open >= 0 && "GET /userdata" in requests.drop(open + 1)
        }
        tap(awaitLabel(R.string.wf_back_to_list))
        awaitLabel(workflow.removeSuffix(".json"), scroll = true)
        assertFalse(nodes().any { it.text?.toString() == future })
    }

    @Test
    fun templateReferenceShowsTheFileAndMissingInputBlocksSubmission() = withWorkflow(templateImage = "cat.webp") { fixture ->
        val mock = fixture.mock
        awaitLabel(app.getString(R.string.gen_image_template, "cat.webp"), scroll = true)
        awaitLabel(app.getString(R.string.gen_image_file_missing, "cat.webp"), scroll = true)
        tap(awaitLabel(R.string.gen_generate))
        awaitNode("missing image reported at the generation bar") {
            it.text?.toString()?.let { text -> "Last frame" in text && "cat.webp" in text } == true
        }
        assertEquals(0, mock.submissions.get())
        assertTrue(mock.requests.any { it == "HEAD /view" })
        val summary = app.getString(R.string.gen_param_base_summary, "coast.safetensors")
        awaitNode("folded base model summary", scroll = true) { it.text?.toString()?.contains(summary) == true }
        val title = app.getString(R.string.gen_advanced_model_parameters)
        tap(awaitNode("advanced model controls") { it.text?.toString()?.contains(title) == true })
        awaitLabel("Composition · #6", scroll = true)
        awaitLabel("Refinement · #7", scroll = true)
    }

    @Test
    fun startupUpdatesRespectSettingsThrottleAndConcurrentManualChecks() = runBlocking {
        val prefName = "iris-update-test-${UUID.randomUUID()}"
        val prefs = app.getSharedPreferences(prefName, Context.MODE_PRIVATE)
        try {
            val calls = AtomicInteger()
            val stable = "v90.0.0"
            val beta = "v90.1.0-beta.10"
            val releases = JSONArray().put(release(stable)).put(release(beta))
            var now = TimeUnit.DAYS.toMillis(1)
            var offline = true
            var heldRequest: CompletableDeferred<Unit>? = null
            val requested = CompletableDeferred<Unit>()
            val updates = UpdateRepository(app, prefs, fetchReleases = {
                calls.incrementAndGet()
                heldRequest?.let { gate ->
                    requested.complete(Unit)
                    withTimeout(5_000) { gate.await() }
                }
                if (offline) throw IOException("offline fixture")
                releases
            }, clock = { now })

            updates.setAutomatic(false)
            updates.checkAtStartup()
            assertEquals(0, calls.get())
            updates.setAutomatic(true)
            updates.checkAtStartup()
            assertNull(updates.startupNotice.value)
            updates.checkAtStartup()
            assertEquals(1, calls.get())
            assertEquals("offline fixture", runCatching { updates.checkManually() }.exceptionOrNull()?.message)

            offline = false
            now += TimeUnit.HOURS.toMillis(7)
            updates.setIncludePrereleases(false)
            updates.checkAtStartup()
            assertEquals(stable, updates.startupNotice.value?.tag)
            updates.acknowledge(requireNotNull(updates.startupNotice.value))
            now += TimeUnit.HOURS.toMillis(7)
            updates.checkAtStartup()
            assertNull(updates.startupNotice.value)

            now += TimeUnit.HOURS.toMillis(7)
            updates.setIncludePrereleases(true)
            val gate = CompletableDeferred<Unit>()
            heldRequest = gate
            val before = calls.get()
            val opening = async { updates.checkAtStartup() }
            withTimeout(5_000) { requested.await() }
            val manual = async(start = CoroutineStart.UNDISPATCHED) { updates.checkManually() }
            gate.complete(Unit)
            opening.await()
            assertEquals(beta, manual.await()?.tag)
            assertEquals(before + 1, calls.get())
            assertNull(updates.startupNotice.value)
        } finally {
            app.deleteSharedPreferences(prefName)
        }
    }

    private fun release(tag: String) = JSONObject().put("tag_name", tag).put("assets", JSONArray().put(
        JSONObject().put("name", "Iris-$tag.apk").put("size", 500L)
            .put("browser_download_url", "https://github.com/Starysoor/Iris/releases/download/$tag/Iris-$tag.apk"),
    ))

    private data class Fixture(
        val name: String,
        val workflow: String,
        val sourceId: String,
        val reference: File,
        val mock: LocalGenerationMock,
        val activity: Activity,
    )

    private fun withWorkflow(templateImage: String? = null, test: (Fixture) -> Unit) = runBlocking {
        val name = "Iris mock coast"
        val workflow = "qa-" + UUID.randomUUID() + ".json"
        val sourceId = UUID.randomUUID().toString()
        val reference = File(app.cacheDir, "$sourceId.png").apply { writeBytes(png(Color.CYAN)) }
        val mock = LocalGenerationMock(templateImage)
        val previousSettings = container.appSettingsStore.settings.value
        MockWebServer().use { server ->
            server.dispatcher = mock
            container.serverSession.connect(server.url("/").toString())
            container.appSettingsStore.save(previousSettings.copy(
                playIntro = false, themeMode = "system", defaultBatchCount = 1,
                autoSaveDrafts = true, autoRestoreDrafts = true, notifyOnFinish = false,
                advancedExpandedByDefault = false,
            ))
            if (Build.VERSION.SDK_INT >= 33) {
                automation.grantRuntimePermission(app.packageName, "android.permission.POST_NOTIFICATIONS")
            }
            val activity = instrumentation.startActivitySync(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            try {
                navigate(Routes.generate(workflow, name))
                test(Fixture(name, workflow, sourceId, reference, mock, activity))
            } catch (failure: AssertionError) {
                val phases = container.generationManager.tasks.value.filter { it.request.workflowPath == workflow }
                    .map { "${it.phase}, remote=${it.promptId}, error=${it.error?.message}" }
                throw AssertionError("${failure.message}. Mock requests: ${mock.requests}. Tasks: $phases", failure)
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
                container.historyRepository.deleteMany(
                    container.historyRepository.items.value.filter { it.wfPath == workflow }.map { it.id },
                )
                container.workflowDraftStore.clear(workflow, server.url("/").toString().removeSuffix("/"))
                container.serverSession.clear()
                container.appSettingsStore.save(previousSettings)
                reference.delete()
            }
        }
    }

    private fun navigate(route: String) = instrumentation.runOnMainSync { container.navigationRequests.request(route) }

    private fun viewerPage(page: Int) = awaitLabel(app.getString(R.string.gen_result_index, page, 3))

    private fun awaitQueued(workflow: String) {
        val queued = app.getString(R.string.gen_queue_position, 1)
        val accepted = app.getString(R.string.gen_server_accepted)
        awaitNode("acknowledged submission") { it.text?.toString() in listOf(queued, accepted) }
        assertTrue(container.generationManager.tasks.value.any {
            it.request.workflowPath == workflow && it.phase == GenerationPhase.QUEUED && it.promptId != null
        })
    }
    private fun awaitLabel(id: Int, scroll: Boolean = false) = awaitLabel(app.getString(id), scroll)

    private fun awaitLabel(text: String, scroll: Boolean = false) = awaitNode(text, scroll) {
        it.text?.toString() == text || it.contentDescription?.toString() == text
    }

    private fun awaitNode(
        description: String, scroll: Boolean = false, match: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 17_000
        var nextScroll = SystemClock.uptimeMillis() + 600
        while (SystemClock.uptimeMillis() < deadline) {
            val visible = nodes()
            visible.firstOrNull(match)?.let { return it }
            if (scroll && SystemClock.uptimeMillis() >= nextScroll) {
                visible.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                nextScroll = SystemClock.uptimeMillis() + 450
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("Could not find $description. Visible: " + nodes().mapNotNull { it.text ?: it.contentDescription })
    }

    private fun awaitCondition(description: String, done: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (done()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $description")
    }

    private fun keyboardVisible(activity: Activity): Boolean {
        var visible = false
        instrumentation.runOnMainSync {
            visible = ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        // The painted footer can change labels before the virtual accessibility tree is refreshed.
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        return buildList {
            fun visit(node: AccessibilityNodeInfo) {
                if (Build.VERSION.SDK_INT < 34 && !node.refresh()) return
                if (node.isVisibleToUser) add(node)
                for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
            }
            automation.rootInActiveWindow?.let(::visit)
        }
    }

    private fun AccessibilityNodeInfo.replaceText(text: String) {
        assertTrue(performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
    }

    private fun bounds(node: AccessibilityNodeInfo): Rect = Rect().also(node::getBoundsInScreen)
    private fun back() {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_BACK")).use {
            it.readBytes()
        }
    }

    private fun tap(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null) {
            if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        tap(bounds(node))
    }

    private fun tap(rect: Rect) {
        val now = SystemClock.uptimeMillis()
        pointer(now, MotionEvent.ACTION_DOWN, rect.exactCenterX(), rect.exactCenterY())
        pointer(now, MotionEvent.ACTION_UP, rect.exactCenterX(), rect.exactCenterY())
    }

    private fun doubleTapViewer() {
        val screen = bounds(requireNotNull(automation.rootInActiveWindow))
        tap(screen)
        SystemClock.sleep(80)
        tap(screen)
        SystemClock.sleep(220)
    }

    private fun outsideViewerImage(aspectRatio: Float = 4f / 3f): Point {
        val screen = bounds(requireNotNull(automation.rootInActiveWindow))
        val imageHeight = screen.width() / aspectRatio
        return if (imageHeight < screen.height()) {
            Point(screen.left + screen.width() / 8, screen.top + ((screen.height() - imageHeight) / 4).toInt())
        } else {
            val imageWidth = screen.height() * aspectRatio
            Point(screen.left + ((screen.width() - imageWidth) / 4).toInt(), screen.top + screen.height() / 3)
        }
    }

    private fun colorDistance(a: Int, b: Int): Int = maxOf(
        kotlin.math.abs(Color.red(a) - Color.red(b)),
        kotlin.math.abs(Color.green(a) - Color.green(b)),
        kotlin.math.abs(Color.blue(a) - Color.blue(b)),
    )

    private fun swipeLeft() {
        val screen = bounds(requireNotNull(automation.rootInActiveWindow))
        val now = SystemClock.uptimeMillis()
        val y = screen.exactCenterY()
        pointer(now, MotionEvent.ACTION_DOWN, screen.left + screen.width() * 0.8f, y)
        for (step in 1..10) {
            SystemClock.sleep(18)
            pointer(now, MotionEvent.ACTION_MOVE, screen.left + screen.width() * (0.8f - step * 0.06f), y)
        }
        pointer(now, MotionEvent.ACTION_UP, screen.left + screen.width() * 0.2f, y)
        SystemClock.sleep(480)
    }

    private fun dragViewerBy(dp: Int) {
        val screen = bounds(requireNotNull(automation.rootInActiveWindow))
        swipe(screen.exactCenterX(), screen.exactCenterY(), 0f, app.resources.displayMetrics.density * dp)
        SystemClock.sleep(360)
    }

    private fun swipe(x: Float, y: Float, dx: Float, dy: Float) {
        val start = SystemClock.uptimeMillis()
        pointer(start, MotionEvent.ACTION_DOWN, x, y)
        for (step in 1..10) {
            SystemClock.sleep(18)
            pointer(start, MotionEvent.ACTION_MOVE, x + dx * step / 10, y + dy * step / 10)
        }
        pointer(start, MotionEvent.ACTION_UP, x + dx, y + dy)
    }

    private fun pointer(start: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            instrumentation.sendPointerSync(event)
        } finally {
            event.recycle()
        }
    }

    private class LocalGenerationMock(private val templateImage: String?) : Dispatcher() {
        enum class Stage { QUEUED, RUNNING, SUCCESS, FAILURE }

        val uploads = AtomicInteger()
        val submissions = AtomicInteger()
        val queueDeletes = AtomicInteger()
        val requests = ConcurrentLinkedQueue<String>()
        @Volatile var prompt: JSONObject? = null
        @Volatile var stage = Stage.QUEUED
        @Volatile var historyUnavailable = false
        @Volatile var workflowFiles: List<String> = emptyList()
        @Volatile var missingWorkflowFiles: Set<String> = emptySet()
        @Volatile private var events: WebSocket? = null

        fun startExecution() {
            stage = Stage.RUNNING
            events?.let(::sendExecutionStart)
        }

        private fun sendExecutionStart(socket: WebSocket) {
            val id = "mock-" + submissions.get()
            socket.send("""{"type":"execution_start","data":{"prompt_id":"$id"}}""")
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = requireNotNull(request.requestUrl)
            val path = url.encodedPath
            val workflowFile = if (path.startsWith("/userdata/")) url.pathSegments.last().substringAfterLast('/') else null
            requests.add("${request.method} $path")
            val id = "mock-" + submissions.get()
            return when {
                path == "/system_stats" -> json("{}")
                path == "/userdata" -> json(JSONArray(workflowFiles.map { JSONObject().put("path", it).put("size", 1024) }).toString())
                workflowFile != null && workflowFile in missingWorkflowFiles -> {
                    // Remove the listing when the stale item is opened, after Create has shown it.
                    workflowFiles = workflowFiles.filterNot { it == workflowFile }
                    MockResponse().setResponseCode(404).setHeader("Connection", "close")
                }
                workflowFile != null -> json(workflow())
                path == "/object_info" -> json(objectInfo())
                path == "/upload/image" -> {
                    val number = uploads.incrementAndGet()
                    json("""{"name":"ref-$number.png"}""")
                }
                path == "/prompt" && request.method == "POST" -> {
                    prompt = runCatching { JSONObject(request.body.readUtf8()).getJSONObject("prompt") }.getOrNull()
                    val number = submissions.incrementAndGet()
                    json("""{"prompt_id":"mock-$number"}""")
                }
                path == "/queue" && request.method == "POST" -> {
                    queueDeletes.incrementAndGet()
                    json("{}")
                }
                path == "/ws" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        events = webSocket
                        if (stage == Stage.RUNNING) sendExecutionStart(webSocket)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        if (events == webSocket) events = null
                        webSocket.close(code, reason)
                    }
                })
                path == "/queue" -> json(when (stage) {
                    Stage.QUEUED -> """{"queue_pending":[[0,"$id"]],"queue_running":[]}"""
                    Stage.RUNNING -> """{"queue_pending":[],"queue_running":[[0,"$id"]]}"""
                    else -> """{"queue_pending":[],"queue_running":[]}"""
                })
                path.startsWith("/history/") && historyUnavailable -> MockResponse().setResponseCode(503).setHeader("Connection", "close")
                path == "/history/$id" && stage == Stage.SUCCESS -> json(
                    """{"$id":{"status":{"status_str":"success","messages":[]},"outputs":{"4":{"images":[
                        {"filename":"coast.png","type":"output"},{"filename":"sky.png","type":"output"},
                        {"filename":"night.png","type":"output"}]}}}}""",
                )
                path == "/history/$id" && stage == Stage.FAILURE -> json(
                    """{"$id":{"status":{"status_str":"error","messages":[["execution_error",{
                        "node_id":"4","node_type":"QASave","exception_message":"Mock generation failed"}]]},"outputs":{}}}""",
                )
                path.startsWith("/history/") -> json("{}")
                path == "/view" && templateImage != null && url.queryParameter("filename") == templateImage ->
                    MockResponse().setResponseCode(404).setHeader("Connection", "close")
                path == "/view" && request.method == "HEAD" -> MockResponse().setHeader("Connection", "close")
                path == "/view" -> {
                    val color = when (url.queryParameter("filename")) {
                        "coast.png" -> Color.rgb(27, 126, 151)
                        "sky.png" -> Color.rgb(186, 117, 155)
                        else -> Color.rgb(52, 51, 113)
                    }
                    MockResponse().setHeader("Connection", "close")
                        .setHeader("Content-Type", "image/png").setBody(Buffer().write(png(color)))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun workflow(): String {
            val missing = templateImage ?: return WORKFLOW
            return JSONObject(WORKFLOW).apply {
                getJSONObject("1").getJSONObject("inputs").put("image", "ok.png")
                getJSONObject("2").getJSONObject("inputs").put("image", missing)
                put("5", JSONObject("""{"class_type":"UNETLoader","inputs":{"unet_name":"coast.safetensors"}}"""))
                put("6", JSONObject("""{"class_type":"KSamplerSelect","_meta":{"title":"Composition"},"inputs":{"sampler_name":"euler"}}"""))
                put("7", JSONObject("""{"class_type":"KSamplerSelect","_meta":{"title":"Refinement"},"inputs":{"sampler_name":"heun"}}"""))
            }.toString()
        }

        private fun objectInfo(): String = JSONObject(OBJECT_INFO).apply {
            put("UNETLoader", JSONObject("""{"input":{"required":{"unet_name":[["coast.safetensors","sky.safetensors"]]}}}"""))
            put("KSamplerSelect", JSONObject("""{"input":{"required":{"sampler_name":[["euler","heun"]]}}}"""))
        }.toString()

        private fun json(body: String) = MockResponse().setHeader("Connection", "close")
            .setHeader("Content-Type", "application/json").setBody(body)
    }

    private companion object {
        const val DEFAULT_PROMPT = "Morning light over the coast"
        const val WORKFLOW = """{
          "1":{"class_type":"LoadImage","_meta":{"title":"First frame"},"inputs":{"image":""}},
          "2":{"class_type":"LoadImage","_meta":{"title":"Last frame"},"inputs":{"image":""}},
          "3":{"class_type":"CLIPTextEncode","inputs":{"text":"$DEFAULT_PROMPT"}},
          "4":{"class_type":"QASave","inputs":{"start":["1",0],"end":["2",0],"conditioning":["3",0]}}
        }"""
        const val OBJECT_INFO = """{
          "LoadImage":{"input":{"required":{"image":[[""],{"image_upload":true}]}}},
          "CLIPTextEncode":{"input":{"required":{"text":["STRING",{"multiline":true}]}}},
          "QASave":{"input":{"required":{"start":["IMAGE"],"end":["IMAGE"],"conditioning":["CONDITIONING"]}},"output_node":true}
        }"""

        fun png(color: Int, width: Int = 160, height: Int = 120): ByteArray {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            return java.io.ByteArrayOutputStream().use {
                bitmap.eraseColor(color)
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                bitmap.recycle()
                it.toByteArray()
            }
        }
    }
}
