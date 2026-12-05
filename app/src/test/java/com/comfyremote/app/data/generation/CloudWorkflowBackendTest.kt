package com.comfyremote.app.data.generation

import com.comfyremote.app.ComfyHttpException
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.data.cloud.CloudProvider
import com.comfyremote.app.data.cloud.CloudResult
import com.comfyremote.app.data.cloud.CloudTaskResult
import com.comfyremote.app.data.cloud.CloudWorkflowSpec
import com.comfyremote.app.data.cloud.CloudWorkflowSummary
import com.comfyremote.app.historyCancelled
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class CloudWorkflowBackendTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun transientPollFailuresAreRetried() = runBlocking {
        val provider = FlakyProvider(failures = 2)
        val backend = CloudWorkflowBackend(
            repository = provider,
            workflowId = "workflow",
            retryCount = 2,
            retryDelayMs = 1,
        )

        val entry = backend.historyEntry("task-1")

        assertNotNull(entry)
        assertEquals(3, provider.calls)
    }

    @Test
    fun pollFailuresStopAtTheRetryBudget() = runBlocking {
        val provider = FlakyProvider(failures = 3)
        val backend = CloudWorkflowBackend(
            repository = provider,
            workflowId = "workflow",
            retryCount = 2,
            retryDelayMs = 1,
        )

        val error = runCatching { backend.historyEntry("task-1") }.exceptionOrNull()

        assertTrue(error is CloudPollingInterrupted)
        assertTrue(error!!.message.orEmpty().contains("Test"))
        assertEquals(3, provider.calls)
    }

    @Test
    fun aCloudPollingOutageContinuesTrackingTheSameTask() = runBlocking {
        val provider = FlakyProvider(failures = 2, failure = ComfyHttpException(503, "temporarily unavailable"))
        val backend = CloudWorkflowBackend(provider, "workflow")
        val saved = mutableListOf<HistoryItem>()
        val history = object : GenerationHistorySink {
            override fun newImageFile(promptId: String, index: Int) = temporary.newFile("result-$index.png")
            override fun add(item: HistoryItem) { saved += item }
        }
        val request = GenerationRequest(
            id = "local-task",
            serverUrl = provider.baseUrl,
            workflowPath = "test:workflow",
            workflowName = "Cloud result fixture",
            provider = provider.id,
            fieldValues = emptyMap(),
            randomSeed = false,
            nodeTitles = emptyMap(),
            fields = emptyList(),
            convertedPrompt = provider.detail("workflow").toJson(),
        )
        val updates = mutableListOf<GenerationTask>()
        val final = GenerationRunner(backend, history, pollDelayMs = 1, timeoutMs = 1_000)
            .run(GenerationTask(request.id, request, clientId = "client")) { updates += it }

        assertTrue(updates.any { it.isActive && it.trackingInterrupted && it.promptId == "task-1" })
        assertEquals(listOf("task-1", "task-1", "task-1"), provider.polledIds)
        assertEquals(1, provider.submissions)
        assertEquals(GenerationPhase.SUCCEEDED, final.phase)
        assertFalse(final.trackingInterrupted)
        assertEquals(request.id, saved.single().id)
    }

    @Test
    fun authorizationErrorsDoNotLookLikeTemporaryDisconnections() = runBlocking {
        val provider = FlakyProvider(failures = 3, failure = ComfyHttpException(401, "invalid token"))
        val backend = CloudWorkflowBackend(provider, "workflow", retryCount = 2)

        val error = runCatching { backend.historyEntry("task-1") }.exceptionOrNull()

        assertTrue(error is IOException && !error.isTransientTrackingError())
        assertTrue(error!!.message.orEmpty().contains("invalid token"))
        assertEquals(1, provider.calls)
    }

    @Test
    fun providerCancellationBecomesACancelledHistoryEntry() = runBlocking {
        val backend = CloudWorkflowBackend(
            repository = FlakyProvider(failures = 0, finalStatus = "CANCELED"),
            workflowId = "workflow",
            providerLabel = "Test Provider",
        )

        val entry = backend.historyEntry("task-1")

        assertNotNull(entry)
        assertTrue(historyCancelled(entry!!))
    }

    @Test
    fun submitFailuresCarryTheRealProviderName() = runBlocking {
        val backend = CloudWorkflowBackend(
            repository = FailingSubmitProvider(),
            workflowId = "gpt-image-2.5",
            providerLabel = "OpenAI",
        )

        val error = runCatching { backend.queuePrompt(JSONObject(), "client") }.exceptionOrNull()

        assertTrue(error is com.comfyremote.app.ComfyException)
        assertTrue(error!!.message.orEmpty().startsWith("OpenAI submit failed"))
        assertFalse(error.message.orEmpty().contains("AutoDL"))
    }

    @Test
    fun providerErrorsUseTheRealProviderLabel() = runBlocking {
        val backend = CloudWorkflowBackend(
            repository = FlakyProvider(failures = 0, finalStatus = "FAILED", message = "boom"),
            workflowId = "workflow",
            providerLabel = "Test Provider",
        )

        val entry = backend.historyEntry("task-1")
        val data = entry!!.getJSONObject("status")
            .getJSONArray("messages")
            .getJSONArray(0)
            .getJSONObject(1)

        assertEquals("Test Provider", data.getString("node_type"))
        assertEquals("boom", data.getString("exception_message"))
        assertFalse(data.getString("exception_message").contains("AutoDL"))
    }

    private class FailingSubmitProvider : CloudProvider {
        override val id: String = "openai"
        override val label: String = "OpenAI"
        override val pathPrefix: String = "openai:"
        override val baseUrl: String = "https://api.openai.com/v1"
        override fun configured(): Boolean = true
        override suspend fun catalog(force: Boolean): List<CloudWorkflowSummary> = emptyList()
        override suspend fun detail(workflowId: String): CloudWorkflowSpec =
            CloudWorkflowSpec(
                id = workflowId,
                name = workflowId,
                kind = "image",
                description = "",
                rules = emptyList(),
            )
        override suspend fun submit(workflowId: String, body: JSONObject): String =
            throw IOException("upstream rejected the key")
        override suspend fun result(taskId: String): CloudTaskResult =
            CloudTaskResult(taskId, "FAILED", emptyList(), "", 0)
        override suspend fun download(url: String): ByteArray = ByteArray(0)
    }

    private class FlakyProvider(
        private val failures: Int,
        private val finalStatus: String = "SUCCESS",
        private val message: String = "",
        private val failure: IOException = IOException("transient"),
    ) : CloudProvider {
        val polledIds = mutableListOf<String>()
        val calls get() = polledIds.size
        var submissions = 0
            private set

        override val id: String = "test"
        override val label: String = "Test"
        override val pathPrefix: String = "test:"
        override val baseUrl: String = "https://example.com"

        override fun configured(): Boolean = true

        override suspend fun catalog(force: Boolean): List<CloudWorkflowSummary> = emptyList()

        override suspend fun detail(workflowId: String): CloudWorkflowSpec =
            CloudWorkflowSpec(
                id = workflowId,
                name = workflowId,
                kind = "image",
                description = "",
                rules = emptyList(),
            )

        override suspend fun submit(workflowId: String, body: JSONObject): String {
            submissions++
            return "task-1"
        }

        override suspend fun result(taskId: String): CloudTaskResult {
            polledIds += taskId
            if (calls <= failures) throw failure
            return CloudTaskResult(
                taskId = taskId,
                status = finalStatus,
                results = if (finalStatus == "SUCCESS") {
                    listOf(CloudResult("https://example.com/out.png", "image", "png", "output"))
                } else {
                    emptyList()
                },
                message = message,
                durationSeconds = 0,
            )
        }

        override suspend fun download(url: String): ByteArray = byteArrayOf(1)
    }
}
