package com.comfyremote.app.feature.generate

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.comfyremote.app.AiSkillDef
import com.comfyremote.app.ComfyRemoteApp
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.data.cloud.CloudInputStore
import com.comfyremote.app.data.cloud.CloudPromptBuilder
import com.comfyremote.app.data.repository.AiSettings
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkflowInputInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ComfyRemoteApp
    private val container = app.container

    @Test
    fun albumAndResultCanFillDifferentWanKeyframes() = runBlocking {
        val id = UUID.randomUUID().toString()
        val dir = File(app.cacheDir, id).apply { mkdirs() }
        val album = png(File(dir, "album.png"), Color.RED)
        val result = png(File(dir, "last.png"), Color.BLUE)
        val video = File(dir, "video.mp4").apply { writeText("video") }
        val corrupt = File(dir, "bad.png").apply { writeText("invalid") }
        val another = png(File(dir, "second.png"), Color.GREEN)
        val item = HistoryItem(id, "source", id, 1, emptyMap(), randomSeed = true,
            images = listOf(video.path, result.path, corrupt.path, another.path, File(dir, "missing.jpg").path), summary = "")
        val vm = GenerateViewModel(container)
        val previousAi = container.aiSettingsStore.load()
        val path = "autodl-model:$id/wan2.7-i2v"
        val staged = mutableListOf<File>()
        try {
            container.historyRepository.add(item)
            val choices = vm.resultImages.first().filter { it.workflow == id }
            assertEquals(listOf(result.path, another.path), choices.map { it.path })
            assertEquals(listOf(2, 4), choices.map { it.position })
            withContext(Dispatchers.Main) { vm.loadWorkflow(path, "Wan") }
            vm.await { it.draft != null }
            withContext(Dispatchers.Main) {
                vm.uploadImagesBatch(listOf(Uri.fromFile(album)), listOf("first_frame_image"))
                vm.useLocalResultAsReference(choices.first().path, fieldKey = "last_frame_image")
            }
            val draft = requireNotNull(vm.await { state ->
                listOf("first_frame_image", "last_frame_image").all { state.uploads[it]?.phase == ImageUploadPhase.READY }
            }.draft)
            assertNotEquals(draft.values["first_frame_image"], draft.values["last_frame_image"])
            for (key in listOf("first_frame_image", "last_frame_image")) {
                val copy = File(requireNotNull(container.cloudInputStore.localPath(draft.values.getValue(key))))
                assertTrue(copy.isFile)
                staged += copy
            }
            assertTrue(result.delete())
            val (body, _) = CloudPromptBuilder.build(requireNotNull(draft.cloud), draft.fields, draft.values,
                false, container.cloudInputStore::toRequestValue)
            val start = body.getString("first_frame_image")
            val end = body.getString("last_frame_image")
            assertTrue(start.startsWith("data:image/jpeg;base64,"))
            assertTrue(end.startsWith("data:image/jpeg;base64,"))
            assertTrue("Each keyframe must send its own image payload", start != end)
            withContext(Dispatchers.Main) {
                vm.useLocalResultAsReference(another.path, fieldKey = "removed_slot")
                vm.useLocalResultAsReference(another.path, fieldKey = "prompt")
            }
            assertEquals(draft.values, vm.state.value.draft?.values)
            MockWebServer().use { server ->
                server.enqueue(chatReply("A subject moves from the opening frame to the closing frame."))
                server.enqueue(chatReply("The camera follows the subject."))
                container.aiSettingsStore.save(AiSettings(server.url("/v1").toString(), "test-key", "test-model"))
                withContext(Dispatchers.Main) {
                    vm.visionRewrite("prompt", CloudInputStore.PREFIX + another.path, "跟随主体移动")
                }
                val rewrite = requireNotNull(vm.await { it.aiResult != null }.aiResult)
                assertEquals("prompt", rewrite.fieldKey)
                assertEquals("The camera follows the subject.", rewrite.text)
                val vision = JSONObject(requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).body.readUtf8())
                val content = vision.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                val images = (0 until content.length()).map { content.getJSONObject(it) }
                    .filter { it.optString("type") == "image_url" }
                assertEquals(3, images.size)
                images.forEach { assertTrue(it.getJSONObject("image_url").getString("url").startsWith("data:image/jpeg;base64,")) }
            }
            withContext(Dispatchers.Main) {
                vm.useLocalResultAsReference(corrupt.path, fieldKey = "last_frame_image")
            }
            val afterFailure = withTimeout(25_000L) {
                vm.state.first { it.uploads["last_frame_image"]?.phase == ImageUploadPhase.FAILED }
            }
            assertEquals(draft.values, afterFailure.draft?.values)
            val originalRevision = vm.state.value.workflowRevision
            val secondPath = "autodl-model:$id-other/wan2.7-i2v"
            withContext(Dispatchers.Main) { vm.loadWorkflow(secondPath, "Other Wan") }
            val secondDraft = requireNotNull(vm.await { it.draft?.workflowPath == secondPath }.draft)
            assertNotEquals(originalRevision, vm.state.value.workflowRevision)
            withContext(Dispatchers.Main) {
                vm.uploadImagesBatch(listOf(Uri.fromFile(album)), listOf("first_frame_image"), originalRevision)
                vm.useLocalResultAsReference(another.path, fieldKey = "last_frame_image", revision = originalRevision)
            }
            assertEquals(secondDraft.values, vm.state.value.draft?.values)
            assertTrue(vm.state.value.uploads.isEmpty())
        } finally {
            vm.viewModelScope.cancel()
            container.aiSettingsStore.save(previousAi)
            vm.state.value.draft?.let { container.workflowDraftStore.clear(path, it.storageServerUrl) }
            container.historyRepository.delete(id)
            staged.forEach { it.delete() }
            dir.deleteRecursively()
        }
    }

    @Test
    fun localVideoWorkflowUploadsTheChosenResultAndAppliesASkillToItsSingleLinePrompt() = runBlocking {
        val image = png(File.createTempFile("iris-result", ".png", app.cacheDir), Color.BLUE)
        val previousAi = container.aiSettingsStore.load()
        val vm = GenerateViewModel(container)
        try {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("{}"))
                server.enqueue(MockResponse().setBody("""{
                    "1":{"class_type":"LoadImage","inputs":{"image":"first.png"}},
                    "2":{"class_type":"LoadImage","inputs":{"image":"old.png"}},
                    "3":{"class_type":"Shot","inputs":{"start":["1",0],"end":["2",0],"motion":"pan left"}},
                    "4":{"class_type":"SaveVideo","inputs":{"video":["3",0]}}
                }"""))
                server.enqueue(MockResponse().setBody("""{
                    "LoadImage":{"input":{"required":{"image":[["first.png","old.png"],{"image_upload":true}]}}},
                    "Shot":{"input":{"required":{"start":["IMAGE"],"end":["IMAGE"],"motion":["STRING"]}}},
                    "SaveVideo":{"input":{"required":{"video":["VIDEO"]}},"output_node":true}
                }"""))
                server.enqueue(MockResponse().setBody("""{"name":"chosen.png","subfolder":"input-refs"}"""))
                server.enqueue(chatReply("slow pan left"))
                container.serverSession.connect(server.url("/").toString())
                container.aiSettingsStore.save(AiSettings(server.url("/v1").toString(), "test-key", "test-model"))
                withContext(Dispatchers.Main) { vm.loadWorkflow("shot.json", "镜头") }
                val draft = requireNotNull(vm.await { it.draft != null }.draft)
                val prompt = requireNotNull(draft.primaryPositivePrompt())
                assertFalse(prompt.multiline)
                assertTrue(prompt.supportsPromptSkills())
                assertEquals(VisionMode.VIDEO, VisionContext.mode(draft))
                withContext(Dispatchers.Main) {
                    vm.useLocalResultAsReference(image.path, fieldKey = "2:image")
                }
                vm.await { it.uploads["2:image"]?.phase == ImageUploadPhase.READY }
                withContext(Dispatchers.Main) {
                    vm.aiExpand(prompt.key, prompt.value, AiSkillDef.NATURAL_DEFAULT)
                }
                vm.await { it.aiResult != null }
                withContext(Dispatchers.Main) { vm.applyAi(true, requireNotNull(vm.state.value.aiResult).text) }
                val values = requireNotNull(vm.state.value.draft).values
                assertEquals("input-refs/chosen.png", values["2:image"])
                assertNull(values["1:image"])
                assertEquals("slow pan left", values["3:motion"])
                val requests = (1..5).map { requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
                val upload = requests.single { it.path?.startsWith("/upload/image") == true }
                assertTrue(upload.body.indexOf(okio.ByteString.of(*image.readBytes())) >= 0)
                val chat = requests.single { it.path == "/v1/chat/completions" }
                assertEquals("pan left", JSONObject(chat.body.readUtf8()).getJSONArray("messages")
                    .getJSONObject(1).getString("content"))
            }
        } finally {
            vm.viewModelScope.cancel()
            vm.state.value.draft?.let { container.workflowDraftStore.clear(it.workflowPath, it.localServerUrl) }
            container.serverSession.clear()
            container.aiSettingsStore.save(previousAi)
            image.delete()
        }
    }

    private suspend fun GenerateViewModel.await(ready: (GenerateUiState) -> Boolean): GenerateUiState {
        val next = withTimeout(25_000L) {
            state.first { ready(it) || it.error != null || it.uploads.values.any { upload -> upload.phase == ImageUploadPhase.FAILED } }
        }
        assertNull(next.error)
        assertTrue(next.uploads.toString(), next.uploads.values.none { it.phase == ImageUploadPhase.FAILED })
        return next
    }

    private fun chatReply(text: String) =
        MockResponse().setBody("""{"choices":[{"message":{"content":${JSONObject.quote(text)}}}]}""")

    private fun png(file: File, color: Int): File {
        val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return file
    }
}
