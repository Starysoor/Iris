package com.comfyremote.app.feature.generate

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.comfyremote.app.AiImagePayload
import com.comfyremote.app.AiResult
import com.comfyremote.app.AiSkillDef
import com.comfyremote.app.SkillExecution
import com.comfyremote.app.TagProfile
import com.comfyremote.app.tagProfileInstruction
import com.comfyremote.app.AppContainer
import com.comfyremote.app.ComfyApi
import com.comfyremote.app.ComfyException
import com.comfyremote.app.ComfyHttpException
import com.comfyremote.app.ConvertedWorkflow
import com.comfyremote.app.DynamicGroup
import com.comfyremote.app.FieldKind
import com.comfyremote.app.LabeledText
import com.comfyremote.app.PromptField
import com.comfyremote.app.WorkflowConverter
import com.comfyremote.app.WorkflowEntry
import com.comfyremote.app.data.cloud.AutoDlConfig
import com.comfyremote.app.data.cloud.draftScopeKey
import com.comfyremote.app.data.cloud.CloudInputStore
import com.comfyremote.app.data.cloud.CloudWorkflowMapping
import com.comfyremote.app.data.cloud.CloudWorkflowSpec
import com.comfyremote.app.data.generation.GenerationPhase
import com.comfyremote.app.data.project.ShotTake
import com.comfyremote.app.data.project.StudioStageDraft
import com.comfyremote.app.data.project.StudioStageMediaBindings
import com.comfyremote.app.data.project.StudioWorkflowRecipes
import com.comfyremote.app.data.generation.GenerationRequest
import com.comfyremote.app.data.generation.GenerationTask
import com.comfyremote.app.data.media.ImagePreprocessor
import com.comfyremote.app.data.media.BoundedMediaInput
import com.comfyremote.app.data.media.GallerySaveFeedback
import com.comfyremote.app.data.media.MediaTypeResolver
import com.comfyremote.app.data.media.decodeSampled
import com.comfyremote.app.data.repository.DraftTransfer
import com.comfyremote.app.data.repository.LocalWorkflowReference
import com.comfyremote.app.data.repository.MissingLocalWorkflow
import com.comfyremote.app.data.reference.ReferenceRole
import com.comfyremote.app.data.repository.PromptPreset
import com.comfyremote.app.data.repository.WorkflowInsight
import com.comfyremote.app.data.repository.WorkflowInsights
import com.comfyremote.app.R
import com.comfyremote.app.invalidPromptImageNames
import com.comfyremote.app.ui.AppStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class WorkflowDraft(
    val workflowPath: String,
    val workflowName: String,
    val fields: List<PromptField>,
    val values: Map<String, String> = emptyMap(),
    val randomSeed: Boolean = true,
    val warnings: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val nodeTitles: Map<String, String> = emptyMap(),
    /** Non-null for a hosted cloud workflow snapshot. */
    val cloud: CloudWorkflowSpec? = null,
    val cloudBaseUrl: String? = null,
    /** The provider whose credential billed this workflow. */
    val cloudProviderLabel: String = "",
    val localServerUrl: String = "",
    val outputKinds: Set<String> = emptySet(),
) {
    val isCloud: Boolean get() = cloud != null
    val studioLinkableKind: String?
        get() = if ("video" in outputKinds) "video" else outputKinds.singleOrNull()?.takeIf {
            it == "image" || it == "audio"
        }

    /** Drafts are scoped per server; cloud drafts use a stable provider+endpoint key. */
    val storageServerUrl: String
        get() = if (isCloud) cloudBaseUrl ?: "cloud:unknown" else ""
}

enum class ImageUploadPhase { UPLOADING, READY, FAILED }

data class ImageUploadStatus(
    val phase: ImageUploadPhase,
    val message: String? = null,
)

enum class PresetApplyMode { ALL, PROMPTS, PARAMETERS }

enum class SubmissionPhase { PREPARING, CONFIRMING, SUBMITTING }

data class PromptUndo(val fieldKey: String, val before: String?, val applied: String)

data class GenerateUiState(
    val loading: Boolean = false,
    val workflowRevision: Long = 0,
    val error: String? = null,
    val missingWorkflow: Boolean = false,
    val draft: WorkflowDraft? = null,
    val insight: WorkflowInsight? = null,
    val activeTaskId: String? = null,
    val submissionPhase: SubmissionPhase? = null,
    val submissionProblem: String? = null,
    val cancelling: Boolean = false,
    val skills: List<AiSkillDef> = AiSkillDef.defaults(),
    val aiBusy: String? = null,
    val aiResult: AiResult? = null,
    val promptUndo: PromptUndo? = null,
    val presets: List<PromptPreset> = emptyList(),
    val presetQuery: String = "",
    val uploads: Map<String, ImageUploadStatus> = emptyMap(),
    val referenceToPlace: String? = null,
    val batchCount: Int = 1,
    val batchLocalQueue: Boolean = true,
    /** Storyboard shots bind one task per shot, so batch controls are locked to 1. */
    val storyboardShot: Boolean = false,
    val message: String? = null,
    /** Repeatable row groups (e.g. the LoRA stack) of the loaded local workflow. */
    val dynamicGroups: List<DynamicGroup> = emptyList(),
) {
    val filteredPresets: List<PromptPreset>
        get() {
            val q = presetQuery.trim()
            val path = draft?.workflowPath
            return presets.asSequence()
                .filter { p ->
                    q.isBlank() || p.title.contains(q, true) || p.folder.contains(q, true) ||
                        p.prompts.any { it.value.contains(q, true) || it.label.contains(q, true) } ||
                        p.tags.any { it.contains(q, true) } ||
                        p.values.values.any { it.contains(q, true) }
                }
                .sortedWith(
                    compareByDescending<PromptPreset> { it.favorite }
                        .thenByDescending { it.workflowPath != null && it.workflowPath == path }
                        .thenBy { it.folder.lowercase() }
                        .thenByDescending { it.lastUsedAt ?: 0L }
                        .thenByDescending { it.createdAt }
                )
                .toList()
        }
}

internal fun resolveNegativePromptSource(
    draft: WorkflowDraft,
    fieldKey: String,
    currentText: String,
): String? {
    val currentField = draft.fields.firstOrNull { it.key == fieldKey }
    if (currentField == null || !currentField.looksLikeNegativePrompt()) {
        return currentText.takeIf(String::isNotBlank)
    }
    val positive = draft.primaryPositivePrompt(requireText = true) ?: return null
    return (draft.values[positive.key] ?: positive.value).takeIf(String::isNotBlank)
}

data class LinkedStudioShot(
    val projectId: String,
    val projectTitle: String,
    val shotNumber: Int,
    val shotId: String? = null,
)

class GenerateViewModel(
    private val container: AppContainer,
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val _linkedShot = MutableStateFlow<LinkedStudioShot?>(null)
    val linkedShot: StateFlow<LinkedStudioShot?> = _linkedShot.asStateFlow()
    val projects = container.projectStore.projects
    private val appSettings = container.appSettingsStore.settings.value
    private val _state = MutableStateFlow(
        GenerateUiState(
            skills = container.aiSkillStore.load(),
            presets = container.promptPresetRepository.load(),
            batchCount = appSettings.defaultBatchCount,
            batchLocalQueue = appSettings.defaultLocalQueue,
        )
    )
    val state: StateFlow<GenerateUiState> = _state.asStateFlow()
    val tasks: StateFlow<List<GenerationTask>> = container.generationManager.tasks
    internal val resultImages = container.historyRepository.items.map(::selectableResultImages).flowOn(Dispatchers.IO)
    val resultLibraryError = container.historyRepository.loadError

    private var converted: ConvertedWorkflow? = null
    private var loadedPath: String? = null
    private val workflowLoadGeneration: Long get() = _state.value.workflowRevision
    private val appliedSeedTasks = mutableSetOf<String>()
    private var draftSaveJob: Job? = null
    private var draftToSave: WorkflowDraft? = null
    private var aiJob: Job? = null
    private var submitJob: Job? = null
    private var cancelJob: Job? = null
    private var pendingStoryboardProjectId: String? = null
    private var pendingStoryboardShotId: String? = null
    private var pendingStudioStageKind: String? = null
    private val storyboardReferenceValuesAtLoad = mutableMapOf<String, String>()
    /** Prevent a missing/failed explicit stage input from silently becoming a paid request. */
    private val failedMappedFieldKeys = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            container.generationManager.persistenceError.collect { error ->
                if (error != null) {
                    _state.update {
                        it.copy(message = AppStrings.get(R.string.gen_vm_persist_failed, error))
                    }
                    container.generationManager.clearPersistenceError()
                }
            }
        }
        viewModelScope.launch {
            container.promptPresetRepository.presets.collect { presets ->
                _state.update { it.copy(presets = presets) }
            }
        }
        viewModelScope.launch {
            container.incomingMedia.pending.collect { pending ->
                if (pending.isNotEmpty() && _state.value.draft?.fields?.any { it.kind == FieldKind.IMAGE } == true) {
                    consumeIncomingMedia()
                }
            }
        }
        viewModelScope.launch {
            container.generationManager.tasks.collect { list ->
                val activeId = _state.value.activeTaskId ?: return@collect
                val task = list.firstOrNull { it.taskId == activeId } ?: return@collect
                if (task.error?.kind == com.comfyremote.app.data.generation.ErrorKind.PROMPT_VALIDATION) {
                    val draft = _state.value.draft
                    if (draft?.workflowPath == task.request.workflowPath) {
                        imageValidationFields(task, draft).forEach { (field, name) ->
                            setUpload(field.key, ImageUploadStatus(ImageUploadPhase.FAILED,
                                AppStrings.get(R.string.gen_image_missing, field.label, name)))
                        }
                    }
                }
                if (task.phase == GenerationPhase.SUCCEEDED && task.seedValues.isNotEmpty() && appliedSeedTasks.add(task.taskId)) {
                    updateDraft { draft ->
                        if (draft.workflowPath == task.request.workflowPath && draft.randomSeed == task.request.randomSeed) {
                            val unchanged = task.seedValues.filterKeys { draft.values[it] == task.request.fieldValues[it] }
                            draft.copy(values = draft.values + unchanged)
                        } else draft
                    }
                }
                val batchId = task.batchId
                if (!task.isActive && batchId != null) {
                    val next = list.asSequence()
                        .filter { it.batchId == batchId && it.isActive }
                        .minByOrNull { it.batchIndex ?: Int.MAX_VALUE }
                    if (next != null && next.taskId != activeId) {
                        _state.update { it.copy(activeTaskId = next.taskId) }
                    }
                }
            }
        }
    }

    fun loadWorkflow(path: String, name: String) {
        if (path.isBlank()) return
        if (loadedPath == path && (_state.value.loading || _state.value.draft != null)) return
        draftSaveJob?.cancel()
        flushDraftSave()
        val generation = workflowLoadGeneration + 1
        aiJob?.cancel()
        loadedPath = path
        pendingStoryboardProjectId = null
        pendingStoryboardShotId = null
        pendingStudioStageKind = null
        _linkedShot.value = null
        storyboardReferenceValuesAtLoad.clear()
        failedMappedFieldKeys.clear()
        _state.update {
            it.copy(loading = true, workflowRevision = generation, error = null, missingWorkflow = false, draft = null, insight = null,
                uploads = emptyMap(), referenceToPlace = null, aiBusy = null, aiResult = null, promptUndo = null,
                submissionPhase = null, submissionProblem = null, cancelling = false,
                dynamicGroups = emptyList())
        }
        viewModelScope.launch {
            runCatching { buildDraft(path, name) }
                .onSuccess { built ->
                    var baseDraft = built.first
                    var conv = built.second
                    if (generation != workflowLoadGeneration) return@onSuccess
                    converted = conv
                    val queued = container.draftTransferRepository.consume(path)?.withRecordedPrompts()
                    val hasSavedStudioLink = savedState.get<String>("studio-path") == path &&
                        savedState.get<String>("studio-project") != null
                    val transfer = queued ?: if (hasSavedStudioLink) restoreStudioDraft(path, name) else null
                    if (hasSavedStudioLink && transfer == null) {
                        _state.update { it.copy(loading = false, error = AppStrings.get(R.string.studio_binding_stale)) }
                        return@onSuccess
                    }
                    pendingStoryboardProjectId = transfer?.storyboardProjectId
                    pendingStoryboardShotId = transfer?.storyboardShotId
                    pendingStudioStageKind = transfer?.studioStageKind
                    saveStudioLink(path)
                    _linkedShot.value = transfer?.storyboardProjectId?.let { projectId ->
                        container.projectStore.project(projectId)?.let { project ->
                            val index = project.shots.indexOfFirst { it.id == transfer.storyboardShotId }
                            // A workflow-recipe stage belongs to a project even without a Shot.
                            LinkedStudioShot(projectId, project.title, if (index >= 0) index + 1 else 0, transfer.storyboardShotId)
                        }
                    }
                    val storyboard = pendingStoryboardProjectId != null && pendingStoryboardShotId != null
                    val remembered = if (transfer == null &&
                        container.appSettingsStore.settings.value.autoRestoreDrafts
                    ) {
                        val primaryKey = baseDraft.storageServerUrl
                            .ifBlank { container.serverSession.url }
                        container.workflowDraftStore.load(path, primaryKey)
                            ?: if (baseDraft.isCloud) {
                                // Older builds scoped cloud drafts by class baseUrl or the local server.
                                legacyCloudDraftKeys(path).firstNotNullOfOrNull { key ->
                                    container.workflowDraftStore.load(path, key)
                                }
                            } else null
                    } else null
                    val mapped = transfer?.let { pending ->
                        if (pending.reuseAcrossWorkflows && pending.workflowPath != path) {
                            ReuseValueMapper.map(pending, baseDraft)
                        } else null
                    }
                    val reuseMessage = when {
                        transfer == null || mapped == null -> null
                        mapped.values.isEmpty() && transfer.values.isNotEmpty() ->
                            AppStrings.get(R.string.gen_vm_reuse_none)
                        mapped.unmapped > 0 ->
                            AppStrings.get(R.string.gen_vm_reuse_partial, mapped.values.size, transfer.values.size)
                        else -> null
                    }
                    val values = (mapped?.values ?: transfer?.values ?: remembered?.values.orEmpty()).toMutableMap()
                    // Rows added on the phone are not part of the saved workflow; rebuild them.
                    conv = WorkflowConverter.restoreGroupRows(conv, values)
                    converted = conv
                    baseDraft = baseDraft.copy(fields = conv.fields)
                    if (storyboard) values.keys.retainAll(baseDraft.fields.mapTo(hashSetOf(), PromptField::key))
                    transfer?.studioPrompt?.let { prompt ->
                        val textFields = baseDraft.fields.filter { it.kind == FieldKind.TEXT && !it.looksLikeNegativePrompt() }
                        val field = textFields.firstOrNull { it.input == "prompt" }
                            ?: textFields.firstOrNull { it.multiline }
                            ?: textFields.singleOrNull()
                        field?.let {
                            if (!transfer.restoreStudioPrompt || it.key !in values) values[it.key] = prompt
                        }
                    }
                    val draft = baseDraft.copy(
                        values = values,
                        randomSeed = transfer?.randomSeed ?: remembered?.randomSeed
                            ?: container.appSettingsStore.settings.value.defaultRandomSeed,
                    )
                    _state.update {
                        it.copy(
                            loading = false,
                            draft = draft,
                            insight = insightFor(draft, conv),
                            skills = container.aiSkillBindingStore.filter(
                                container.aiSkillStore.load(), "${draft.workflowName} $name", path,
                            ),
                            activeTaskId = null,
                            batchCount = if (storyboard) 1
                                else container.appSettingsStore.settings.value.defaultBatchCount,
                            storyboardShot = storyboard,
                            message = reuseMessage,
                            dynamicGroups = conv.dynamicGroups.values.toList(),
                        )
                    }
                    val exactFields = transfer?.referenceFieldPaths.orEmpty().toMutableMap()
                    val multipleReferences = transfer?.referenceLocalPaths.orEmpty()
                        .filter(String::isNotBlank)
                    transfer?.referenceRolePaths.orEmpty().forEach { (role, path) ->
                        val imageFields = draft.fields.filter { it.kind == FieldKind.IMAGE }
                        val field = imageFields.firstOrNull { it.referenceRole == role }
                            ?: if (role == ReferenceRole.START_FRAME) {
                                imageFields.singleOrNull { it.referenceRole != ReferenceRole.END_FRAME }
                            } else null
                        if (field != null) exactFields.putIfAbsent(field.key, path)
                        else {
                            failedMappedFieldKeys += role.name
                            _state.update { it.copy(message = AppStrings.get(R.string.studio_binding_missing_role, role.name)) }
                        }
                    }
                    val freeImages = draft.fields.filter { it.kind == FieldKind.IMAGE && it.key !in exactFields }
                    val remaining = multipleReferences.filterNot { it in exactFields.values }
                    if (remaining.size > freeImages.size && transfer?.studioStageKind != null) {
                        failedMappedFieldKeys += "references"
                        _state.update { it.copy(message = AppStrings.get(
                            R.string.studio_binding_reference_overflow, remaining.size, freeImages.size,
                        )) }
                    } else if (failedMappedFieldKeys.isEmpty()) {
                        freeImages.zip(remaining).forEach { (field, path) -> exactFields[field.key] = path }
                        if (exactFields.isNotEmpty()) {
                            applyFieldReferencePaths(exactFields, initial = storyboard, generation = generation)
                        } else {
                            transfer?.referenceLocalPath?.takeIf(String::isNotBlank)?.let { reference ->
                                if (transfer.chooseReferenceField) offerResultAsReference(reference, generation)
                                else useLocalResultAsReference(reference, initial = storyboard)
                            }
                        }
                    }
                    consumeIncomingMedia()
                }
                .onFailure { e ->
                    if (generation != workflowLoadGeneration) return@onFailure
                    val missing = e is MissingLocalWorkflow
                    val error = if (missing) AppStrings.get(R.string.wf_missing_file, name) else e.message ?: "error"
                    _state.update { it.copy(loading = false, error = error, missingWorkflow = missing) }
                }
        }
    }

    private fun saveStudioLink(path: String) {
        savedState["studio-path"] = path
        savedState["studio-project"] = pendingStoryboardProjectId
        savedState["studio-shot"] = pendingStoryboardShotId
        savedState["studio-stage"] = pendingStudioStageKind
    }

    private fun restoreStudioDraft(path: String, name: String): DraftTransfer? {
        val projectId = savedState.get<String>("studio-project") ?: return null
        val project = container.projectStore.project(projectId) ?: return null
        val shotId = savedState.get<String>("studio-shot")
        val kind = savedState.get<String>("studio-stage")
        val bindings = StudioStageMediaBindings.effective(project.stageMediaBindings, path, shotId)
        val fieldPaths = StudioStageMediaBindings.localPaths(bindings, project.assets) { File(it).canRead() }
            ?: return null
        val shot = shotId?.let { id -> project.shots.firstOrNull { it.id == id } ?: return null }
        if (shot != null) return StudioWorkflowRecipes.shotTransfer(project, shot, kind ?: "video", path, name, fieldPaths)
        return DraftTransfer(
            workflowPath = path, workflowName = name,
            values = project.defaultValues.takeIf { project.workflowPath == path }.orEmpty(),
            randomSeed = true, storyboardProjectId = projectId, studioStageKind = kind, referenceFieldPaths = fieldPaths,
        )
    }

    /**
     * Optional Create→Studio association. A shot stage requires a known output type.
     */
    fun linkCurrentDraft(projectId: String?, shotId: String?) {
        val draft = _state.value.draft ?: return
        val active = _state.value.activeTaskId?.let { id -> tasks.value.firstOrNull { it.taskId == id } }
        if (active?.isActive == true) return
        if (projectId == null) {
            pendingStoryboardProjectId = null
            pendingStoryboardShotId = null
            pendingStudioStageKind = null
            _linkedShot.value = null
            saveStudioLink(draft.workflowPath)
            failedMappedFieldKeys.clear()
            _state.update { it.copy(storyboardShot = false) }
            return
        }
        val project = container.projectStore.project(projectId) ?: return
        val index = if (shotId != null) project.shots.indexOfFirst { it.id == shotId } else -1
        val stage = draft.studioLinkableKind
        if (shotId != null && (stage == null || index < 0 ||
                project.shots[index].status == "running")) {
            _state.update { it.copy(message = AppStrings.get(R.string.board_err_choose_workflow)) }
            return
        }
        pendingStoryboardProjectId = projectId
        pendingStoryboardShotId = shotId
        pendingStudioStageKind = if (shotId == null) null else stage
        saveStudioLink(draft.workflowPath)
        _linkedShot.value = LinkedStudioShot(projectId, project.title, index + 1, shotId)
        _state.update { current ->
            current.copy(storyboardShot = shotId != null,
                batchCount = if (shotId != null) 1 else current.batchCount)
        }
    }

    fun saveDraftToShot() {
        val draft = _state.value.draft ?: return
        val linked = _linkedShot.value ?: return
        val shotId = linked.shotId ?: return
        val stage = pendingStudioStageKind ?: draft.studioLinkableKind ?: return
        val saved = saveShotParameters(linked.projectId, shotId, stage, draft)
        _state.update {
            it.copy(message = AppStrings.get(if (saved) R.string.studio_shot_draft_saved else R.string.board_err_persist))
        }
    }

    /** Pre-2.3.0 cloud drafts used a raw base URL or the active local server as their key. */
    private fun legacyCloudDraftKeys(path: String): List<String> = buildList {
        container.cloudProviders.forPath(path)?.baseUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { add(it) }
        container.serverSession.url.takeIf { it.isNotBlank() }?.let { add(it) }
    }.distinct()

    private suspend fun buildDraft(path: String, name: String): Pair<WorkflowDraft, ConvertedWorkflow> {
        val cloudProvider = container.cloudProviders.forPath(path)
        if (cloudProvider != null) {
            val workflowId = path.removePrefix(cloudProvider.pathPrefix)
            val spec = cloudProvider.detail(workflowId)
            val fields = CloudWorkflowMapping.fields(spec)
            val warnings = CloudWorkflowMapping.warnings(spec)
            val notes = listOf(
                spec.version.takeIf(String::isNotBlank)?.let { AppStrings.get(R.string.gen_workflow_version, it) },
                spec.content.takeUnless { it == spec.description },
                AppStrings.get(R.string.gen_vm_cloud_note, cloudProvider.label),
                if (spec.kind == "video" && spec.rules.any { it.name.startsWith("ref_image_") }) {
                    AppStrings.get(R.string.gen_vm_multi_ref_note)
                } else {
                    null
                },
            ).filterNotNull().filter(String::isNotBlank).distinct()
            val prompt = spec.toJson()
            return WorkflowDraft(
                workflowPath = path,
                workflowName = spec.name.ifBlank { name },
                fields = fields,
                warnings = warnings,
                notes = notes,
                cloud = spec,
                cloudBaseUrl = cloudProvider.draftScopeKey(),
                cloudProviderLabel = cloudProvider.label,
                outputKinds = if (spec.unavailableReason.isBlank()) setOf(spec.kind) else emptySet(),
            ) to ConvertedWorkflow(prompt, fields, warnings, notes)
        }
        val localServer = container.serverSession.url
        val conv = container.workflowRepository.convert(WorkflowEntry(path, name, ""))
        val titles = conv.prompt.keys().asSequence().associateWith { nodeId ->
            conv.prompt.optJSONObject(nodeId)?.optJSONObject("_meta")?.optString("title").orEmpty()
        }
        return WorkflowDraft(
            workflowPath = path,
            workflowName = name,
            fields = conv.fields,
            warnings = conv.warnings,
            notes = conv.notes,
            nodeTitles = titles,
            localServerUrl = localServer,
            outputKinds = conv.outputKinds,
        ) to conv
    }

    fun updateValue(key: String, value: String) {
        failedMappedFieldKeys.remove(key)
        val upload = _state.value.uploads[key]
        if (upload != null && upload.phase != ImageUploadPhase.UPLOADING) clearUpload(key)
        updateDraft { it.copy(values = it.values + (key to value)) }
    }

    internal fun beginPromptEdit(key: String, revision: Long) {
        if (revision != workflowLoadGeneration) return
        updateDraft { draft ->
            val field = draft.fields.firstOrNull { it.key == key }
            if (field != null && draft.hasUntouchedPrompt(field)) draft.copy(values = draft.values + (key to ""))
            else draft
        }
    }

    fun resetParameter(key: String) = updateDraft { draft -> draft.copy(values = draft.values - key) }

    fun chooseAnotherWorkflow(): DraftTransfer? {
        val draft = _state.value.draft ?: return null
        flushDraftSave()
        return DraftTransfer(
            workflowPath = draft.workflowPath, workflowName = draft.workflowName,
            values = draft.values, randomSeed = draft.randomSeed, sourceFields = draft.fields,
            serverUrl = draft.localServerUrl.takeIf(String::isNotBlank), reuseAcrossWorkflows = true,
            storyboardProjectId = pendingStoryboardProjectId, storyboardShotId = pendingStoryboardShotId,
            studioStageKind = pendingStudioStageKind, carryRecordedPrompts = false,
        ).also(container.draftTransferRepository::put)
    }

    fun refreshLocalDefinition() {
        val draft = _state.value.draft?.takeUnless { it.isCloud } ?: return
        val generation = workflowLoadGeneration
        container.objectInfoCache.invalidate()
        viewModelScope.launch {
            runCatching { buildDraft(draft.workflowPath, draft.workflowName) }.onSuccess { (fresh, reloaded) ->
                val current = _state.value.draft
                if (generation != workflowLoadGeneration || current?.workflowPath != draft.workflowPath) return@onSuccess
                // Rows added on the phone live in the draft values, not in the saved workflow.
                val updated = WorkflowConverter.restoreGroupRows(reloaded, current.values)
                converted = updated
                val keys = updated.fields.mapTo(hashSetOf(), PromptField::key) +
                    updated.dynamicGroups.values.mapTo(hashSetOf()) { WorkflowConverter.groupRowsKey(it.key) }
                val merged = fresh.copy(fields = updated.fields,
                    values = current.values.filterKeys { it in keys }, randomSeed = current.randomSeed)
                _state.update { it.copy(draft = merged, insight = insightFor(merged, updated),
                    uploads = it.uploads.filterKeys { key -> key in keys },
                    dynamicGroups = updated.dynamicGroups.values.toList(),
                    message = AppStrings.get(R.string.gen_definition_refreshed)) }
            }.onFailure { error ->
                if (generation == workflowLoadGeneration) {
                    _state.update { it.copy(message = error.message ?: error.javaClass.simpleName) }
                }
            }
        }
    }
    fun toggleRandomSeed() = updateDraft { it.copy(randomSeed = !it.randomSeed) }

    /** Adds one more row (e.g. another LoRA) to a repeatable group of the loaded workflow. */
    fun addGroupRow(groupKey: String) = resizeGroup(groupKey, +1)

    /** Removes the last row the user added; rows saved in the workflow are kept. */
    fun removeGroupRow(groupKey: String) {
        val group = converted?.dynamicGroups?.get(groupKey) ?: return
        if (group.addedRows > 0) resizeGroup(groupKey, -1)
    }

    private fun resizeGroup(groupKey: String, delta: Int) {
        val current = converted ?: return
        val rows = current.dynamicGroups[groupKey]?.rows?.plus(delta) ?: return
        val updated = WorkflowConverter.withGroupRows(current, groupKey, rows)
        if (updated === current) return
        converted = updated
        val resized = updated.dynamicGroups.getValue(groupKey)
        val keys = updated.fields.mapTo(hashSetOf(), PromptField::key)
        updateDraft { draft ->
            val values = draft.values.filterKeys { it in keys }.toMutableMap()
            // Only rows beyond the saved workflow need remembering across restarts.
            val countKey = WorkflowConverter.groupRowsKey(groupKey)
            if (resized.addedRows > 0) values[countKey] = resized.rows.toString() else values.remove(countKey)
            draft.copy(fields = updated.fields, values = values)
        }
        _state.update { it.copy(dynamicGroups = updated.dynamicGroups.values.toList()) }
    }
    fun setPresetQuery(value: String) = _state.update { it.copy(presetQuery = value) }
    fun setBatchCount(value: Int) {
        if (_state.value.storyboardShot) return
        _state.update { it.copy(batchCount = value.coerceIn(1, MAX_BATCH)) }
    }
    fun toggleBatchLocalQueue() = _state.update { it.copy(batchLocalQueue = !it.batchLocalQueue) }
    fun clearMessage() = _state.update { it.copy(message = null) }
    fun dismissAiResult() = _state.update { it.copy(aiResult = null) }

    fun resetRememberedDraft() {
        val draft = _state.value.draft ?: return
        if (_state.value.uploads.values.any { it.phase == ImageUploadPhase.UPLOADING }) return
        container.workflowDraftStore.clear(
            draft.workflowPath,
            draft.storageServerUrl.ifBlank { container.serverSession.url },
        )
        var reset = converted ?: return
        reset.dynamicGroups.values.filter { it.addedRows > 0 }.forEach { group ->
            reset = WorkflowConverter.withGroupRows(reset, group.key, group.savedRows)
        }
        converted = reset
        _state.update { it.copy(dynamicGroups = reset.dynamicGroups.values.toList(), uploads = emptyMap(), submissionProblem = null) }
        updateDraft {
            it.copy(
                fields = reset.fields,
                values = emptyMap(),
                randomSeed = container.appSettingsStore.settings.value.defaultRandomSeed,
            )
        }
        _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_defaults_restored)) }
    }

    fun generate() {
        if (submitJob?.isActive == true || _state.value.submissionPhase != null || _state.value.cancelling) return
        val current = _state.value.activeTaskId?.let { id -> tasks.value.firstOrNull { it.taskId == id } }
        if (current?.canResumeTracking == true) {
            container.generationManager.recoverExisting(current.taskId)
            return
        }
        val draft = _state.value.draft ?: return
        val cv = converted ?: return
        if (!draft.isCloud && !container.serverSession.connected) {
            reportSubmissionProblem(AppStrings.get(R.string.gen_vm_server_disconnected))
            return
        }
        if (!draft.isCloud && draft.localServerUrl != container.serverSession.url) {
            reportSubmissionProblem(AppStrings.get(R.string.studio_local_server_required, draft.localServerUrl))
            return
        }
        if (pendingStudioStageKind?.let { it !in draft.outputKinds } == true) {
            reportSubmissionProblem(AppStrings.get(R.string.board_err_choose_workflow))
            return
        }
        if (draft.isCloud) {
            val provider = container.cloudProviders.forPath(draft.workflowPath)
            if (provider == null || !provider.configured()) {
                val name = provider?.label ?: draft.workflowName
                reportSubmissionProblem(AppStrings.get(R.string.gen_vm_cloud_token_missing, name))
                return
            }
            if (!container.cloudProviders.isEnabled(provider.id)) {
                reportSubmissionProblem(AppStrings.get(R.string.gen_vm_cloud_provider_disabled, provider.label))
                return
            }
        }
        if (_state.value.uploads.values.any { it.phase == ImageUploadPhase.UPLOADING }) {
            reportSubmissionProblem(AppStrings.get(R.string.gen_vm_wait_media))
            return
        }
        if (failedMappedFieldKeys.isNotEmpty()) {
            reportSubmissionProblem(AppStrings.get(R.string.studio_binding_upload_failed))
            return
        }
        val blocking = _state.value.insight?.blockingIssues.orEmpty()
        if (blocking.isNotEmpty()) {
            reportSubmissionProblem(AppStrings.get(R.string.gen_vm_fix_compat, blocking.first().message))
            return
        }
        if (current?.isActive == true || (current?.batchId != null && tasks.value.any { it.batchId == current.batchId && it.isActive })) return

        val projectId = pendingStoryboardProjectId
        val shotId = pendingStoryboardShotId
        val storyboard = projectId != null && shotId != null
        if (storyboard) {
            val status = container.projectStore.project(projectId)
                ?.shots?.firstOrNull { it.id == shotId }?.status
            val busy = tasks.value.any { task ->
                task.isActive && task.request.storyboardProjectId == projectId &&
                    task.request.storyboardShotId == shotId &&
                    (task.request.studioStageKind ?: "video") == (pendingStudioStageKind ?: "video")
            }
            if (status == "running" || busy) {
                reportSubmissionProblem(AppStrings.get(R.string.gen_vm_storyboard_running))
                return
            }
            if (pendingStudioStageKind == null || pendingStudioStageKind == "video") {
                syncStoryboardReference(projectId, shotId, draft)
            }
            if (!saveShotParameters(projectId, shotId, pendingStudioStageKind ?: "video", draft)) {
                reportSubmissionProblem(AppStrings.get(R.string.board_err_persist))
                return
            }
        }

        persistDraftNow(draft)
        val count = effectiveBatchCount(storyboard, _state.value.batchCount)
        val requests = (0 until count).map { index -> buildRequest(draft, cv, index) }
        val localQueue = _state.value.batchLocalQueue
        val revision = workflowLoadGeneration
        _state.update { it.copy(submissionPhase = SubmissionPhase.PREPARING, submissionProblem = null) }
        submitJob = viewModelScope.launch {
            try {
                if (!draft.isCloud && !verifyLocalImages(draft, revision)) return@launch
                if (revision != workflowLoadGeneration) return@launch
                _state.update { it.copy(submissionPhase = SubmissionPhase.SUBMITTING) }
                val ids = container.cloudSubmissionGate.submit(requests, localQueue, draft.cloud?.pricing?.label) { waiting ->
                    if (revision == workflowLoadGeneration) {
                        _state.update { it.copy(submissionPhase = if (waiting) SubmissionPhase.CONFIRMING else SubmissionPhase.SUBMITTING) }
                    }
                }
                if (ids.isEmpty()) return@launch
                val request = requests.first()
                if (projectId != null && shotId != null && request.isPrimaryStudioShot) {
                    val seed = request.fields.firstOrNull { it.kind == FieldKind.SEED }
                        ?.let { field -> request.fieldValues[field.key] }
                    container.projectStore.attachTask(
                        projectId,
                        shotId,
                        ids.first(),
                        takeSeed = ShotTake(
                            providerId = request.provider,
                            workflowPath = request.workflowPath,
                            values = request.fieldValues,
                            seed = seed,
                            costEstimate = request.estimatedCloudCost?.toDouble(),
                        ),
                    )
                }
                if (revision == workflowLoadGeneration) {
                    _state.update { it.copy(activeTaskId = ids.first(), submissionPhase = null) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (revision == workflowLoadGeneration) reportSubmissionProblem(error.message ?: error.javaClass.simpleName)
            } finally {
                if (revision == workflowLoadGeneration) _state.update { it.copy(submissionPhase = null) }
            }
        }
    }

    private fun reportSubmissionProblem(message: String) = _state.update { it.copy(submissionProblem = message) }

    private suspend fun verifyLocalImages(draft: WorkflowDraft, revision: Long): Boolean {
        val api = container.serverSession.api?.takeIf { it.base == draft.localServerUrl }
        if (api == null) {
            reportSubmissionProblem(AppStrings.get(R.string.studio_local_server_required, draft.localServerUrl))
            return false
        }
        val checked = mutableMapOf<String, Boolean>()
        var missing: String? = null
        for (field in draft.fields.filter { it.kind == FieldKind.IMAGE }) {
            val name = (draft.values[field.key] ?: field.value).takeIf(String::isNotBlank) ?: continue
            val exists = checked[name] ?: try {
                api.inputImageExists(name).also { checked[name] = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (revision == workflowLoadGeneration) reportSubmissionProblem(error.message ?: error.javaClass.simpleName)
                return false
            }
            if (revision != workflowLoadGeneration) return false
            val stillSelected = _state.value.draft?.let { (it.values[field.key] ?: field.value) == name } == true
            if (!exists) {
                val message = AppStrings.get(R.string.gen_image_missing, field.label, name)
                if (stillSelected) setUpload(field.key, ImageUploadStatus(ImageUploadPhase.FAILED, message))
                if (missing == null) missing = message
            } else if (stillSelected && _state.value.uploads[field.key]?.phase == ImageUploadPhase.FAILED) {
                clearUpload(field.key)
            }
        }
        if (missing != null) reportSubmissionProblem(missing)
        return missing == null
    }

    private fun imageValidationFields(task: GenerationTask, draft: WorkflowDraft): Map<PromptField, String> {
        val missing = invalidPromptImageNames(task.error?.message.orEmpty())
        if (missing.isEmpty()) return emptyMap()
        return buildMap {
            for (field in task.request.fields) {
                if (field.kind != FieldKind.IMAGE) continue
                val name = task.request.fieldValues[field.key] ?: field.value
                val current = draft.fields.firstOrNull { it.key == field.key } ?: continue
                if ((draft.values[field.key] ?: current.value) == name &&
                    missing.any { it == name || it == name.substringAfterLast('/') }) put(field, name)
            }
        }
    }

    private fun saveShotParameters(projectId: String, shotId: String, stage: String, draft: WorkflowDraft): Boolean {
        val values = draft.fields
            .filterNot { it.kind.isMedia }
            .associate { field -> field.key to (draft.values[field.key] ?: field.value) }
        val workflowPath = if (draft.isCloud) draft.workflowPath else {
            LocalWorkflowReference.parse(draft.workflowPath)?.key()
                ?: LocalWorkflowReference(draft.localServerUrl, draft.workflowPath).key()
        }
        val workflowId = LocalWorkflowReference.parse(workflowPath)?.workflowPath ?: workflowPath.substringAfter(':')
        val providerId = container.cloudProviders.forPath(workflowPath)?.id ?: "comfyui"
        return container.projectStore.saveShotDraft(projectId, shotId,
            StudioStageDraft(stage, workflowPath, values, draft.randomSeed), providerId, workflowId)
    }

    /** Persists a manually changed reference so Regenerate opens the same image. */
    private fun syncStoryboardReference(projectId: String, shotId: String, draft: WorkflowDraft) {
        val shot = container.projectStore.project(projectId)
            ?.shots?.firstOrNull { it.id == shotId } ?: return
        // Multi-reference shots are already described by their project asset ids.
        if (shot.referenceAssetIds.isNotEmpty()) return
        val imageField = draft.fields.firstOrNull { it.kind == FieldKind.IMAGE } ?: return
        val current = draft.values[imageField.key] ?: imageField.value
        val initial = storyboardReferenceValuesAtLoad[imageField.key]
        if (current.isBlank()) {
            if (initial != null) {
                container.projectStore.setReference(projectId, shotId, null, manual = true)
            }
            return
        }
        if (current == initial) return
        val localPath = container.cloudInputStore.localPath(current) ?: return
        container.projectStore.setReference(projectId, shotId, localPath, manual = true)
    }

    private fun fieldValue(
        draft: WorkflowDraft,
        values: Map<String, String>,
        inputName: String,
    ): String? {
        val field = draft.fields.firstOrNull { it.input == inputName } ?: return null
        return (values[field.key] ?: field.value).takeIf { it.isNotBlank() }
    }

    private fun cloudCostEstimate(draft: WorkflowDraft, values: Map<String, String>): Int? {
        val spec = draft.cloud ?: return null
        val duration = fieldValue(draft, values, "duration")
            ?: fieldValue(draft, values, "audio_duration")
        if (spec.kind == "audio" && duration == null) return null
        val resolution = fieldValue(draft, values, "resolution")
        return spec.pricing?.estimate(resolution, duration?.toIntOrNull())
    }

    private fun buildRequest(draft: WorkflowDraft, cv: ConvertedWorkflow, batchOffset: Int): GenerationRequest {
        var values = draft.values
        if (!draft.randomSeed && batchOffset > 0) {
            draft.fields.filter { it.kind == FieldKind.SEED }.forEach { field ->
                val raw = values[field.key] ?: field.value
                val seed = raw.toLongOrNull()
                if (seed != null) {
                    val base = Math.floorMod(seed, WorkflowConverter.SEED_MAX)
                    val varied = (base + batchOffset) % WorkflowConverter.SEED_MAX
                    values = values + (field.key to varied.toString())
                }
            }
        }
        val cloudProvider = if (draft.isCloud) container.cloudProviders.forPath(draft.workflowPath) else null
        return GenerationRequest(
            id = UUID.randomUUID().toString(),
            provider = cloudProvider?.id ?: "comfyui",
            providerLabel = cloudProvider?.label.orEmpty(),
            serverUrl = cloudProvider?.endpoint() ?: draft.localServerUrl,
            workflowPath = draft.workflowPath,
            workflowName = draft.workflowName,
            fieldValues = values,
            randomSeed = draft.randomSeed,
            nodeTitles = draft.nodeTitles,
            fields = draft.fields,
            convertedPrompt = JSONObject(cv.prompt.toString()),
            createdAt = System.currentTimeMillis() + batchOffset,
            estimatedCloudCost = if (draft.isCloud) cloudCostEstimate(draft, values) else null,
            storyboardProjectId = pendingStoryboardProjectId,
            storyboardShotId = pendingStoryboardShotId,
            studioStageKind = pendingStudioStageKind,
        )
    }

    fun cancelActiveTask(taskId: String) {
        if (cancelJob?.isActive == true || _state.value.cancelling) return
        val current = tasks.value.firstOrNull { it.taskId == _state.value.activeTaskId } ?: return
        val task = tasks.value.firstOrNull { it.taskId == taskId } ?: return
        val batch = task.batchId
        if (task.taskId != current.taskId && (batch == null || batch != current.batchId)) return
        val ids = if (batch == null) listOf(taskId) else tasks.value.filter { it.batchId == batch && it.isActive }.map { it.taskId }
        val revision = workflowLoadGeneration
        _state.update { it.copy(cancelling = true, submissionProblem = null) }
        cancelJob = viewModelScope.launch {
            try {
                val outcomes = container.generationManager.cancelMany(ids)
                if (revision == workflowLoadGeneration) {
                    outcomes.firstNotNullOfOrNull { it.error }?.let(::reportSubmissionProblem)
                }
            } finally {
                if (revision == workflowLoadGeneration) _state.update { it.copy(cancelling = false) }
            }
        }
    }

    fun retryActiveTask() {
        val id = _state.value.activeTaskId ?: return
        val task = tasks.value.firstOrNull { it.taskId == id } ?: return
        // A running remote task is not a retry candidate: duplicate submits can incur charges.
        if (task.isActive) return
        val request = task.request.copy(
            id = UUID.randomUUID().toString(),
            createdAt = System.currentTimeMillis(),
        )
        val projectId = request.storyboardProjectId
        val shotId = request.storyboardShotId
        viewModelScope.launch {
            val ids = try {
                container.cloudSubmissionGate.submit(listOf(request), localQueue = false)
            } catch (error: Exception) {
                _state.update { it.copy(message = error.message ?: error.javaClass.simpleName) }
                return@launch
            }
            ids.firstOrNull()?.let { newId ->
                if (projectId != null && shotId != null && request.isPrimaryStudioShot) {
                    val original = container.projectStore.project(projectId)
                        ?.shots?.firstOrNull { it.id == shotId }
                    container.projectStore.attachTask(
                        projectId, shotId, newId,
                        takeSeed = ShotTake(
                            providerId = request.provider,
                            workflowPath = request.workflowPath,
                            prompt = original?.prompt.orEmpty(),
                            values = request.fieldValues,
                            referenceAssetIds = original?.referenceAssetIds.orEmpty(),
                            costEstimate = request.estimatedCloudCost?.toDouble(),
                        ),
                    )
                }
                _state.update { it.copy(activeTaskId = newId) }
            }
        }
    }

    fun aiExpand(fieldKey: String, currentText: String, skill: AiSkillDef) {
        val draft = _state.value.draft ?: return
        if (_state.value.aiBusy != null || draft.fields.none { it.key == fieldKey && it.supportsPromptSkills() }) return
        var source = currentText
        if (skill.id == AiSkillDef.DEFAULT_NEG_ID) {
            val resolved = resolveNegativePromptSource(draft, fieldKey, currentText)
            if (resolved.isNullOrBlank()) {
                _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_need_positive)) }
                return
            }
            source = resolved
        }
        if (source.isBlank() && skill.id != AiSkillDef.DEFAULT_NEG_ID) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_need_prompt)) }
            return
        }
        val settings = container.aiSettingsStore.load()
        if (!settings.configured) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_ai_not_configured)) }
            return
        }
        val tagSkill = skill.id == AiSkillDef.DEFAULT_TAGS_ID || skill.id == AiSkillDef.DEFAULT_NSFW_TAGS_ID
        val profile = TagProfile.entries.firstOrNull { it.name == settings.tagProfile } ?: TagProfile.AUTO
        val systemPrompt = if (tagSkill) {
            listOf(skill.systemPrompt, tagProfileInstruction(profile, draft.workflowName))
                .filter(String::isNotBlank)
                .joinToString("\n\n")
        } else {
            skill.systemPrompt
        }
        runPromptSkill(fieldKey, "$fieldKey|${skill.id}") { container.aiRepository.chat(systemPrompt, source) }
    }

    private fun runPromptSkill(fieldKey: String, busy: String, request: suspend () -> String) {
        val generation = workflowLoadGeneration
        _state.update { it.copy(aiBusy = busy) }
        aiJob = viewModelScope.launch {
            val result = runCatching { request() }
            if (generation != workflowLoadGeneration) return@launch
            result.onSuccess { out -> _state.update { it.copy(aiBusy = null, aiResult = AiResult(fieldKey, out)) } }
                .onFailure { error -> _state.update { it.copy(aiBusy = null, message = error.message ?: "AI error") } }
        }
    }

    fun applyAi(replace: Boolean, newText: String) {
        val result = _state.value.aiResult ?: return
        val draft = _state.value.draft ?: return
        val field = draft.fields.firstOrNull { it.key == result.fieldKey && it.supportsPromptSkills() } ?: return
        val before = draft.values[field.key]
        val text = before ?: field.value
        val applied = if (replace || text.isBlank()) newText else "$text, $newText"
        updateValue(field.key, applied)
        _state.update { it.copy(aiResult = null, promptUndo = PromptUndo(field.key, before, applied)) }
    }

    fun finishPromptUndo(change: PromptUndo, undo: Boolean) {
        if (_state.value.promptUndo != change) return
        if (undo) updateDraft { draft ->
            if (draft.values[change.fieldKey] != change.applied) draft
            else draft.copy(values = if (change.before == null) draft.values - change.fieldKey
                else draft.values + (change.fieldKey to change.before))
        }
        _state.update { it.copy(promptUndo = null) }
    }

    fun saveCurrentPreset() {
        val draft = _state.value.draft ?: return
        val prompts = currentPrompts(draft)
        if (prompts.isEmpty()) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_nothing_to_save)) }
            return
        }
        container.promptPresetRepository.add(
            PromptPreset(
                id = "preset_${System.currentTimeMillis()}",
                title = prompts.first().value.take(32),
                prompts = prompts,
                workflowPath = draft.workflowPath,
                createdAt = System.currentTimeMillis(),
                tags = listOf("prompt"),
                folder = draft.workflowName,
            )
        )
        _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_saved_to_library)) }
    }

    fun saveCurrentWorkflowPreset() {
        val draft = _state.value.draft ?: return
        val values = draft.fields.associate { field -> field.key to (draft.values[field.key] ?: field.value) }
        val prompts = currentPrompts(draft)
        container.promptPresetRepository.add(
            PromptPreset(
                id = "workflow_${System.currentTimeMillis()}",
                title = (prompts.firstOrNull()?.value?.take(28)?.takeIf(String::isNotBlank) ?: draft.workflowName),
                prompts = prompts,
                workflowPath = draft.workflowPath,
                createdAt = System.currentTimeMillis(),
                serverUrl = draft.storageServerUrl.ifBlank { container.serverSession.url }
                    .takeIf { it.isNotBlank() },
                values = values,
                randomSeed = draft.randomSeed,
                tags = listOf("workflow"),
                folder = draft.workflowName,
            )
        )
        _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_workflow_preset_saved)) }
    }

    fun deletePreset(id: String) { container.promptPresetRepository.delete(id) }
    fun togglePresetFavorite(id: String) { container.promptPresetRepository.toggleFavorite(id) }
    fun updatePresetMeta(id: String, title: String, tags: String, folder: String) {
        container.promptPresetRepository.updateMeta(
            id,
            title,
            tags.split(',', '，', '#').map(String::trim).filter(String::isNotBlank),
            folder,
        )
    }

    fun exportPresets(): String = container.promptPresetRepository.exportJson()

    fun importPresets(raw: String) {
        val count = runCatching { container.promptPresetRepository.importJson(raw) }.getOrElse {
            _state.update { state -> state.copy(message = AppStrings.get(R.string.gen_vm_import_failed, it.message ?: "invalid JSON")) }
            return
        }
        _state.update { it.copy(message = AppStrings.plural(R.plurals.gen_vm_imported, count, count)) }
    }

    fun applyPreset(preset: PromptPreset, mode: PresetApplyMode = PresetApplyMode.ALL) {
        container.promptPresetRepository.markUsed(preset.id)
        val current = _state.value.draft
        val targetServer = current?.storageServerUrl?.ifBlank { container.serverSession.url }.orEmpty()
        val fieldsByKey = current?.fields?.associateBy { it.key }.orEmpty()
        val mediaAllowed = preset.serverUrl != null && preset.serverUrl == targetServer
        val skippedMedia = if (current != null && !mediaAllowed && preset.isWorkflowPreset) {
            preset.values.keys.count { key ->
                fieldsByKey[key]?.kind?.isMedia == true
            }
        } else 0
        updateDraft { draft ->
            val textFields = draft.fields.filter { it.kind == FieldKind.TEXT }
            val textKeys = textFields.mapTo(hashSetOf()) { it.key }
            val parameterKeys = draft.fields
                .filter { it.kind == FieldKind.PARAM || it.kind == FieldKind.SEED }
                .mapTo(hashSetOf()) { it.key }
            val knownKeys = draft.fields.mapTo(hashSetOf()) { it.key }
            val fields = draft.fields.associateBy { it.key }
            var values = draft.values

            if (preset.isWorkflowPreset && preset.workflowPath == draft.workflowPath) {
                val accepted = preset.values.filterKeys { key ->
                    key in knownKeys &&
                        (mediaAllowed || fields[key]?.kind?.isMedia != true)
                }
                when (mode) {
                    PresetApplyMode.ALL -> values = values + accepted
                    PresetApplyMode.PROMPTS -> values = values + accepted.filterKeys { it in textKeys }
                    PresetApplyMode.PARAMETERS -> values = values + accepted.filterKeys { it in parameterKeys }
                }
            }

            if (!preset.isWorkflowPreset || mode != PresetApplyMode.PARAMETERS) {
                val byLabel = preset.prompts.associateBy { it.label }
                textFields.forEachIndexed { index, field ->
                    val prompt = byLabel[field.label] ?: preset.prompts.getOrNull(index)
                    if (prompt != null) values = values + (field.key to prompt.value)
                }
            }

            draft.copy(
                values = values,
                randomSeed = if (mode != PresetApplyMode.PROMPTS) preset.randomSeed ?: draft.randomSeed else draft.randomSeed,
            )
        }
        if (skippedMedia > 0) {
            _state.update {
                it.copy(message = AppStrings.get(R.string.gen_vm_preset_media_skipped, skippedMedia))
            }
        }
    }

    fun uploadTimedMedia(fieldKey: String, uri: Uri, revision: Long) {
        if (revision != workflowLoadGeneration) return
        val draft = _state.value.draft ?: return
        val field = draft.fields.firstOrNull { it.key == fieldKey &&
            (it.kind == FieldKind.AUDIO || it.kind == FieldKind.VIDEO) } ?: return
        val generation = workflowLoadGeneration
        viewModelScope.launch {
            setUpload(fieldKey, ImageUploadStatus(ImageUploadPhase.UPLOADING))
            runCatching { storeTimedMedia(draft, field, uri) }
                .onSuccess { name ->
                    if (generation != workflowLoadGeneration) return@onSuccess
                    updateValue(fieldKey, name)
                    clearUpload(fieldKey)
                }
                .onFailure { e ->
                    if (generation == workflowLoadGeneration) {
                        setUpload(fieldKey, ImageUploadStatus(ImageUploadPhase.FAILED, e.message))
                    }
                }
        }
    }

    private suspend fun storeTimedMedia(draft: WorkflowDraft, field: PromptField, uri: Uri): String {
        val api = if (draft.isCloud) null else container.serverSession.require()
        val file = container.cloudInputStore.copyMedia(
            uri, field.kind, draft.cloud?.rule(field.input)?.acceptedMediaTypes.orEmpty(), draft.isCloud,
        )
        if (api == null) return CloudInputStore.PREFIX + file.absolutePath
        try {
            return api.uploadMedia(file, CloudInputStore.mimeForExt(file.extension))
        } finally {
            file.delete()
        }
    }

    fun uploadImagesBatch(
        uris: List<Uri>,
        fieldKeys: List<String>? = null,
        revision: Long = workflowLoadGeneration,
    ) {
        if (revision != workflowLoadGeneration) return
        val draft = _state.value.draft ?: return
        val imageFields = draft.fields.filter { it.kind == FieldKind.IMAGE }
        val fieldsByKey = imageFields.associateBy { it.key }
        val fields = fieldKeys?.take(uris.size)?.map { fieldsByKey[it] ?: return }
            ?: imageFields.take(uris.size)
        stageImageInputs(fields) { index, _ ->
            if (draft.isCloud) {
                container.cloudInputStore.saveFromUri(uris[index], cloudImageDimension())
            } else {
                uploadOne(requireInputServer(draft), uris[index])
            }
        }
    }

    fun reportImagePickerFailure(revision: Long, fieldKey: String, message: String) {
        if (revision != workflowLoadGeneration) return
        if (_state.value.draft?.fields?.any { it.key == fieldKey && it.kind == FieldKind.IMAGE } != true) return
        setUpload(fieldKey, ImageUploadStatus(ImageUploadPhase.FAILED, message))
    }

    fun offerResultAsReference(localPath: String, revision: Long) {
        if (revision != workflowLoadGeneration) return
        val fields = _state.value.draft?.fields.orEmpty().filter { it.kind == FieldKind.IMAGE }
        when (fields.size) {
            0 -> _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_no_reference_input)) }
            1 -> useLocalResultAsReference(localPath, fieldKey = fields.single().key, revision = revision)
            else -> _state.update { it.copy(referenceToPlace = localPath) }
        }
    }

    fun dismissReferencePlacement() = _state.update { it.copy(referenceToPlace = null) }

    fun useLocalResultAsReference(
        localPath: String,
        initial: Boolean = false,
        fieldKey: String? = null,
        revision: Long = workflowLoadGeneration,
    ) {
        if (revision != workflowLoadGeneration) return
        val draft = _state.value.draft ?: return
        val field = draft.fields.firstOrNull { it.kind == FieldKind.IMAGE && (fieldKey == null || it.key == fieldKey) }
        if (field == null) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_no_reference_input)) }
            return
        }
        stageImageInputs(listOf(field), initial) { _, target ->
            referenceValueFor(draft, target, localPath)
        }
    }

    private fun stageImageInputs(
        fields: List<PromptField>,
        initial: Boolean = false,
        store: suspend (Int, PromptField) -> String,
    ) {
        if (fields.isEmpty() || fields.any { _state.value.uploads[it.key]?.phase == ImageUploadPhase.UPLOADING }) return
        val generation = workflowLoadGeneration
        fields.forEach { setUpload(it.key, ImageUploadStatus(ImageUploadPhase.UPLOADING)) }
        viewModelScope.launch {
            for ((index, field) in fields.withIndex()) {
                if (generation != workflowLoadGeneration) return@launch
                val result = runCatching { store(index, field) }
                if (generation != workflowLoadGeneration) return@launch
                if (_state.value.draft?.fields?.none { it.key == field.key && it.kind == FieldKind.IMAGE } != false) continue
                result.onSuccess { name ->
                    if (initial) storyboardReferenceValuesAtLoad[field.key] = name
                    updateValue(field.key, name)
                    if (initial) clearUpload(field.key)
                    else setUpload(field.key, ImageUploadStatus(ImageUploadPhase.READY))
                }.onFailure { e ->
                    setUpload(field.key, ImageUploadStatus(ImageUploadPhase.FAILED, e.message))
                }
            }
        }
    }

    private fun requireInputServer(draft: WorkflowDraft): ComfyApi = container.serverSession.require().also { api ->
        check(api.base == draft.localServerUrl) {
            AppStrings.get(R.string.studio_local_server_required, draft.localServerUrl)
        }
    }

    /**
     * Explicit media input handoff. Keys must match real draft field keys;
     * no positional fallback and no silent truncation. All staged uploads are
     * awaited by the existing paid-submission gate.
     */
    private fun applyFieldReferencePaths(
        paths: Map<String, String>,
        initial: Boolean,
        generation: Long,
    ) {
        val draft = _state.value.draft ?: return
        val fields = draft.fields.associateBy { it.key }
        val incompatible = paths.filter { (key, path) ->
            val field = fields[key] ?: return@filter true
            val type = field.kind.mediaType ?: return@filter true
            val file = File(path)
            !file.isFile || !file.canRead() || !MediaTypeResolver.mimeType(path).startsWith("$type/")
        }
        if (incompatible.isNotEmpty()) {
            failedMappedFieldKeys += incompatible.keys
            incompatible.keys.filter { it in fields }.forEach { key ->
                setUpload(key, ImageUploadStatus(ImageUploadPhase.FAILED,
                    AppStrings.get(R.string.studio_binding_wrong_type)))
            }
            _state.update { it.copy(message = AppStrings.get(R.string.studio_binding_upload_failed)) }
            return
        }
        paths.keys.forEach { setUpload(it, ImageUploadStatus(ImageUploadPhase.UPLOADING)) }
        viewModelScope.launch {
            paths.forEach { (key, path) ->
                if (generation != workflowLoadGeneration ||
                    _state.value.draft?.workflowPath != draft.workflowPath) return@launch
                val field = fields.getValue(key)
                val result = runCatching { referenceValueFor(draft, field, path) }
                result.onSuccess { value ->
                    if (generation != workflowLoadGeneration ||
                        _state.value.draft?.workflowPath != draft.workflowPath) return@onSuccess
                    if (initial) storyboardReferenceValuesAtLoad[key] = value
                    updateValue(key, value)
                    clearUpload(key)
                }.onFailure { error ->
                    if (generation != workflowLoadGeneration ||
                        _state.value.draft?.workflowPath != draft.workflowPath) return@onFailure
                    failedMappedFieldKeys += key
                    setUpload(key, ImageUploadStatus(ImageUploadPhase.FAILED, error.message))
                }
            }
        }
    }

    private suspend fun referenceValueFor(
        draft: WorkflowDraft,
        field: PromptField,
        localPath: String,
    ): String {
        if (field.kind != FieldKind.IMAGE) {
            return storeTimedMedia(draft, field, Uri.fromFile(File(localPath)))
        }
        if (draft.isCloud) {
            return container.cloudInputStore.saveFromFile(localPath, cloudImageDimension())
        }
        val file = File(localPath)
        val ext = file.extension.ifBlank { "png" }
        return requireInputServer(draft).uploadMedia(
            file, CloudInputStore.mimeForExt(ext), "result_ref_${UUID.randomUUID()}.$ext",
        )
    }

    /** One-tap handoff from a generated image to the configured cloud video workflow. */
    fun prepareCloudVideo(localPath: String): Pair<String, String>? {
        val workflow = container.appSettingsStore.settings.value.defaultVideoWorkflowId.trim()
        val path = when {
            workflow.isBlank() -> null
            // Newer settings store the provider-scoped path already.
            ':' in workflow -> workflow
            // Legacy setting: a bare AutoDL workflow id. Never route it to
            // AutoDL when the user disabled that provider.
            else -> {
                val autoDl = container.cloudProviders.byId(AutoDlConfig.PROVIDER)
                if (autoDl != null && autoDl.configured() && container.cloudProviders.isEnabled(autoDl.id)) {
                    autoDl.pathPrefix + workflow
                } else {
                    null
                }
            }
        }
        if (path == null) {
            _state.update {
                it.copy(message = AppStrings.get(R.string.gen_vm_no_video_workflow))
            }
            return null
        }
        val name = AppStrings.get(R.string.gen_vm_cloud_video)
        container.draftTransferRepository.put(
            DraftTransfer(
                workflowPath = path,
                workflowName = name,
                values = emptyMap(),
                randomSeed = true,
                referenceLocalPath = localPath,
            )
        )
        return path to name
    }

    /**
     * Sends the actual image + the user's instruction to the vision model and
     * proposes a rewritten prompt. The model sees the picture; this is not a
     * text-only "imagine the image" request.
     */
    fun visionRewrite(targetFieldKey: String?, imageValue: String, instruction: String) {
        if (_state.value.aiBusy != null) return
        val draft = _state.value.draft ?: return
        val target = draft.fields.firstOrNull { it.key == targetFieldKey && it.supportsPromptSkills() }
            ?: draft.primaryPositivePrompt()
        if (target == null) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_no_prompt_field)) }
            return
        }
        val settings = container.aiSettingsStore.load()
        if (!settings.configured) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_ai_not_configured)) }
            return
        }
        val references = VisionContext.references(draft, draft.values, imageValue)
        if (references.isEmpty()) {
            _state.update { it.copy(message = AppStrings.get(R.string.gen_vm_pick_image)) }
            return
        }
        val mode = VisionContext.mode(draft)
        val skill = container.aiSkillStore.load().firstOrNull { it.id == AiSkillDef.DEFAULT_VISION_ID }
            ?: AiSkillDef.VISION_REWRITE_DEFAULT
        runPromptSkill(target.key, "vision:${target.key}") {
            val payloads = mutableListOf<AiImagePayload>()
            references.take(MAX_VISION_IMAGES).forEach { reference ->
                val bytes = loadVisionImageBytes(reference.value) ?: return@forEach
                val (prepared, ext) = withContext(Dispatchers.IO) {
                    ImagePreprocessor.prepare(bytes, null, 1024, 84, forceJpeg = true)
                }
                payloads += AiImagePayload(
                    bytes = prepared,
                    mime = CloudInputStore.mimeForExt(ext),
                    role = reference.role,
                    order = reference.order,
                    label = reference.label,
                )
            }
            if (payloads.isEmpty()) {
                throw ComfyException(AppStrings.get(R.string.gen_vm_cannot_read_image))
            }
            val current = draft.values[target.key] ?: target.value
            val requestText = VisionContext.userText(instruction, current, mode, references)
            if (skill.execution == SkillExecution.MULTI_STAGE) {
                val analysis = container.aiRepository.visionChat(
                    systemPrompt = SkillRuntime.visionAnalysisSystemPrompt(mode),
                    userText = requestText,
                    images = payloads,
                )
                container.aiRepository.chat(
                    systemPrompt = SkillRuntime.plannerSystemPrompt(skill.systemPrompt, mode, references),
                    userText = SkillRuntime.plannerUserText(
                        instruction, current, analysis, references,
                    ),
                )
            } else {
                container.aiRepository.visionChat(
                    systemPrompt = VisionContext.systemPrompt(skill.systemPrompt, mode, references),
                    userText = requestText,
                    images = payloads,
                )
            }
        }
    }

    private suspend fun loadVisionImageBytes(value: String): ByteArray? = withContext(Dispatchers.IO) {
        container.cloudInputStore.readBytes(value)?.let { return@withContext it }
        if (value.startsWith("data:")) {
            return@withContext runCatching {
                java.util.Base64.getDecoder().decode(value.substringAfter(','))
            }.getOrNull()
        }
        val bitmap = runCatching { container.serverSession.require().fetchInputImage(value) }.getOrNull()
            ?: return@withContext null
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        }
    }

    private fun cloudImageDimension(): Int =
        container.appSettingsStore.settings.value.maxImageDimension.coerceIn(1024, 2048)

    internal suspend fun loadInputPreview(name: String, revision: Long): ReferenceImagePreview {
        val draft = _state.value.draft?.takeIf { revision == workflowLoadGeneration } ?: return ReferenceImagePreview()
        return withContext(Dispatchers.IO) {
            if (draft.isCloud) {
                val local = container.cloudInputStore.localPath(name)
                ReferenceImagePreview(local?.let { decodeSampled(it, 512) })
            } else {
                val api = container.serverSession.api?.takeIf { it.base == draft.localServerUrl }
                try {
                    ReferenceImagePreview(api?.fetchInputImage(name))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: ComfyHttpException) {
                    ReferenceImagePreview(missing = error.statusCode == 400 || error.statusCode == 404)
                } catch (_: Exception) {
                    ReferenceImagePreview()
                }
            }
        }
    }

    fun saveResult(bitmap: Bitmap) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { container.galleryExporter.savePng(bitmap) }
                .onSuccess { _state.update { it.copy(message = container.galleryExporter.savedMessage()) } }
                .onFailure { e -> _state.update { it.copy(message = container.galleryExporter.failMessage(e)) } }
        }
    }

    private val _saveFeedback = MutableStateFlow<GallerySaveFeedback?>(null)
    val saveFeedback: StateFlow<GallerySaveFeedback?> = _saveFeedback.asStateFlow()
    private var saveMediaJob: Job? = null

    fun saveMedia(path: String) {
        // Duplicate taps while a large video is copying must not create
        // multiple gallery entries or start competing disk writes.
        if (saveMediaJob?.isActive == true) return
        _saveFeedback.value = GallerySaveFeedback.saving(path)
        saveMediaJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    container.galleryExporter.saveMediaFile(path) { progress ->
                        _saveFeedback.value = GallerySaveFeedback.saving(path, progress)
                    }
                }
            }
            result.onSuccess {
                _saveFeedback.value = GallerySaveFeedback.success(path)
                _state.update { it.copy(message = container.galleryExporter.savedMessage()) }
            }.onFailure { error ->
                _saveFeedback.value = GallerySaveFeedback.failure(
                    path, error.message ?: error.javaClass.simpleName)
                _state.update { it.copy(message = container.galleryExporter.failMessage(error)) }
            }
        }
    }
    private fun currentPrompts(draft: WorkflowDraft): List<LabeledText> = draft.fields
        .filter { it.kind == FieldKind.TEXT }
        .map { LabeledText(it.label, draft.values[it.key] ?: it.value) }
        .filter { it.value.isNotBlank() }

    private fun consumeIncomingMedia() {
        val draft = _state.value.draft ?: return
        if (draft.fields.none { it.kind == FieldKind.IMAGE }) return
        val pending = container.incomingMedia.drain()
        if (pending.isNotEmpty()) uploadImagesBatch(pending)
    }

    private suspend fun uploadOne(api: ComfyApi, uri: Uri): String {
        val ctx = container.app
        val raw = withContext(Dispatchers.IO) {
            ctx.contentResolver.openInputStream(uri)?.use {
                BoundedMediaInput.read(it, BoundedMediaInput.MAX_IMAGE_BYTES)
            }
        } ?: throw ComfyException(AppStrings.get(R.string.gen_vm_read_image_failed))
        val (bytes, ext) = withContext(Dispatchers.IO) {
            ImagePreprocessor.prepare(
                raw,
                ctx.contentResolver.getType(uri),
                container.appSettingsStore.settings.value.maxImageDimension,
            )
        }
        return api.uploadImage(bytes, "mobile_${UUID.randomUUID()}.$ext")
    }

    private fun insightFor(draft: WorkflowDraft, cv: ConvertedWorkflow? = converted): WorkflowInsight {
        draft.cloud?.let { spec ->
            return CloudWorkflowMapping.analyze(spec, draft.fields, draft.values)
        }
        val actual = cv ?: return WorkflowInsight(emptySet(), emptyList())
        return WorkflowInsights.analyze(actual.prompt, draft.fields, draft.values, draft.warnings, actual.blockingProblems)
    }

    private fun updateDraft(block: (WorkflowDraft) -> WorkflowDraft) {
        val current = _state.value.draft ?: return
        val next = block(current)
        if (next == current) return
        _state.update { state -> state.copy(draft = next, insight = insightFor(next), submissionProblem = null) }
        scheduleDraftSave(next)
    }

    private fun scheduleDraftSave(draft: WorkflowDraft) {
        draftSaveJob?.cancel()
        draftToSave = draft.takeIf { pendingStoryboardShotId == null }
        if (draftToSave == null) return
        draftSaveJob = viewModelScope.launch {
            delay(450)
            flushDraftSave()
        }
    }

    private fun flushDraftSave() {
        val draft = draftToSave ?: return
        draftToSave = null
        persistDraftNow(draft, draft.storageServerUrl.ifBlank { draft.localServerUrl })
    }

    override fun onCleared() {
        flushDraftSave()
        super.onCleared()
    }

    private fun persistDraftNow(draft: WorkflowDraft, serverUrl: String = "") {
        if (pendingStoryboardShotId != null || !container.appSettingsStore.settings.value.autoSaveDrafts) return
        val key = serverUrl.ifBlank { draft.storageServerUrl.ifBlank { container.serverSession.url } }
        if (key.isNotBlank()) {
            container.workflowDraftStore.save(draft.workflowPath, key, draft.values, draft.randomSeed)
        }
    }

    private fun setUpload(key: String, status: ImageUploadStatus) {
        _state.update { it.copy(uploads = it.uploads + (key to status)) }
    }

    private fun clearUpload(key: String) {
        _state.update { it.copy(uploads = it.uploads - key) }
    }

    companion object {
        internal const val MAX_BATCH = 16
        private const val MAX_VISION_IMAGES = 8
    }
}

/** Storyboard shots bind exactly one task; ordinary workflows keep their configured batch. */
internal fun effectiveBatchCount(storyboard: Boolean, configured: Int): Int =
    if (storyboard) 1 else configured.coerceIn(1, GenerateViewModel.MAX_BATCH)
