package com.comfyremote.app.feature.generate

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.comfyremote.app.FieldKind
import com.comfyremote.app.R
import com.comfyremote.app.PromptField
import com.comfyremote.app.data.reference.ReferenceRole
import com.comfyremote.app.data.repository.DraftTransfer
import com.comfyremote.app.feature.project.referenceRoleLabel
import com.comfyremote.app.data.cloud.CloudInputStore
import com.comfyremote.app.ui.LocalAppSettings
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.BannerTone
import com.comfyremote.app.ui.components.DetailTopBar
import com.comfyremote.app.ui.components.ErrorCard
import com.comfyremote.app.ui.components.InfoBanner
import com.comfyremote.app.ui.components.IrisScaffold
import com.comfyremote.app.ui.components.SectionHeader
import com.comfyremote.app.ui.components.TextAction
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenerateScreen(
    viewModel: GenerateViewModel,
    workflowPath: String,
    workflowName: String,
    onBack: () -> Unit,
    onOpenTask: (String) -> Unit,
    onOpenCloudVideo: (String, String) -> Unit,
    onOpenProject: (String, String?) -> Unit,
    onSwitchWorkflow: (DraftTransfer) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val linkedShot by viewModel.linkedShot.collectAsState()
    val saveFeedback by viewModel.saveFeedback.collectAsState()
    val projects by viewModel.projects.collectAsState()
    val tasks by viewModel.tasks.collectAsState()
    val appSettings = LocalAppSettings.current
    val draft = state.draft
    val workflowRevision = state.workflowRevision
    val selectedTask = tasks.firstOrNull { it.taskId == state.activeTaskId }
    val batch = selectedTask?.batchId?.let { id -> tasks.filter { it.batchId == id }.sortedBy { it.batchIndex } }.orEmpty()
    val task = selectedTask?.takeIf { it.isActive } ?: batch.firstOrNull { it.isActive } ?: selectedTask
    val running = task?.isActive == true
    val busy = running || state.submissionPhase != null || state.cancelling
    val importing = state.uploads.values.any { it.phase == ImageUploadPhase.UPLOADING }
    val results = if (batch.isEmpty()) task?.results.orEmpty() else batch.flatMap { it.results }
    val visibleResults = results.takeLast(2)
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val snackbar = remember { SnackbarHostState() }
    val formScroll = rememberLazyListState()
    val referenceGrid = rememberLazyGridState()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(workflowPath, workflowName) { viewModel.loadWorkflow(workflowPath, workflowName) }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); viewModel.clearMessage() }
    }
    LaunchedEffect(state.promptUndo) {
        val undo = state.promptUndo ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(context.getString(R.string.gen_prompt_applied),
            actionLabel = context.getString(R.string.action_undo), withDismissAction = true)
        viewModel.finishPromptUndo(undo, result == SnackbarResult.ActionPerformed)
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    var pendingImageKeys by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var pendingImageRevision by rememberSaveable { mutableStateOf(0L) }
    var resultPickerField by rememberSaveable(workflowPath, workflowRevision) { mutableStateOf<String?>(null) }
    var pendingMediaField by rememberSaveable(workflowPath, workflowRevision) { mutableStateOf<String?>(null) }
    var pendingMediaRevision by rememberSaveable { mutableStateOf(0L) }
    var audioPreview by remember { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    fun finishImagePick(uris: List<Uri>) {
        val keys = pendingImageKeys
        pendingImageKeys = arrayListOf()
        if (uris.isNotEmpty() && keys.isNotEmpty()) {
            viewModel.uploadImagesBatch(uris, keys, pendingImageRevision)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        finishImagePick(listOfNotNull(uri))
    }
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val key = pendingMediaField
        pendingMediaField = null
        if (uri != null && key != null) viewModel.uploadTimedMedia(key, uri, pendingMediaRevision)
    }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        finishImagePick(uris)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        cameraUri = null
        finishImagePick(if (ok) listOfNotNull(uri) else emptyList())
    }
    fun launchImagePicker(keys: List<String>, launch: () -> Unit) {
        pendingImageKeys = ArrayList(keys)
        pendingImageRevision = workflowRevision
        runCatching(launch).onFailure {
            pendingImageKeys = arrayListOf()
            cameraUri = null
            viewModel.reportImagePickerFailure(workflowRevision, keys.first(), context.getString(R.string.gen_image_picker_unavailable))
        }
    }

    var advancedOpen by rememberSaveable { mutableStateOf(appSettings.advancedExpandedByDefault) }
    var notesOpen by rememberSaveable { mutableStateOf(appSettings.notesExpandedByDefault) }
    var modelInfoOpen by rememberSaveable(workflowPath) { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(false) }
    var linkPickerOpen by remember { mutableStateOf(false) }
    var linkProjectId by remember { mutableStateOf<String?>(null) }
    var compareOpen by remember { mutableStateOf(false) }
    val resultGroup = task?.batchId ?: task?.taskId
    var viewingResult by rememberSaveable(resultGroup) { mutableStateOf<String?>(null) }
    var selectedResult by rememberSaveable(resultGroup) { mutableStateOf(0) }
    var visionTarget by remember { mutableStateOf<VisionRequest?>(null) }
    var cloudCancelTaskId by rememberSaveable(workflowPath) { mutableStateOf<String?>(null) }
    val primaryTextKey = draft?.primaryPositivePrompt()?.key
    val resultLabel = stringResource(R.string.gen_result_label)

    IrisScaffold(
        snackbarHostState = snackbar,
        topBar = {
            DetailTopBar(
                title = draft?.workflowName ?: workflowName,
                onBack = onBack,
                subtitle = if (draft?.isCloud == true) {
                    stringResource(
                        R.string.gen_cloud_subtitle,
                        draft.cloudProviderLabel.ifBlank { stringResource(R.string.gen_cloud_provider_generic) },
                    )
                } else null,
                subtitleColor = MaterialTheme.colorScheme.secondary,
                actions = {
                    if (draft != null) {
                        TextAction(
                            stringResource(R.string.gen_defaults), viewModel::resetRememberedDraft,
                            modifier = Modifier.widthIn(max = 110.dp), enabled = !busy && !importing,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { modelInfoOpen = true }) {
                            Icon(Icons.Outlined.Info, stringResource(R.string.gen_model_info),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
            )
        },
        bottomBar = if (draft == null) null else ({
            GenerationActionBar(
                state = state,
                task = task,
                keyboardVisible = keyboardVisible,
                onGenerate = viewModel::generate,
                onViewResults = results.firstOrNull()?.let { output -> { viewingResult = output.localPath } },
                onOpenTask = task?.let { current -> { onOpenTask(current.taskId) } },
                onCancel = task?.let { current ->
                    {
                        if (current.request.provider != "comfyui") cloudCancelTaskId = current.taskId
                        else viewModel.cancelActiveTask(current.taskId)
                    }
                },
            )
        }),
    ) { pad ->
        when {
            state.loading -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null -> Box(Modifier.padding(pad).fillMaxSize().padding(Spacing.xl), contentAlignment = Alignment.Center) {
                ErrorCard(
                    title = stringResource(R.string.gen_load_failed),
                    detail = state.error,
                    actionLabel = if (state.missingWorkflow) stringResource(R.string.wf_back_to_list) else null,
                    onAction = onBack.takeIf { state.missingWorkflow },
                )
            }
            draft == null -> Unit
            else -> {
                val imageFields = draft.fields.orderedImages()
                val audioFields = draft.fields.filter { it.kind == FieldKind.AUDIO }
                val videoFields = draft.fields.filter { it.kind == FieldKind.VIDEO }
                val textFields = draft.fields.filter { it.kind == FieldKind.TEXT }
                val seedFields = draft.fields.filter { it.kind == FieldKind.SEED }
                val paramFields = draft.fields.filter { it.kind == FieldKind.PARAM }
                val aiIdle = state.aiBusy == null

                LazyColumn(
                    modifier = Modifier.padding(pad).fillMaxSize().imePadding(),
                    state = formScroll,
                    contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(if (appSettings.compactUi) Spacing.sm else Spacing.md),
                ) {
                    fun advancedParameters() {
                        if (paramFields.isEmpty() && state.dynamicGroups.isEmpty()) return
                        item("advanced") {
                            AdvancedParamsCard(
                                fields = paramFields,
                                values = draft.values,
                                expanded = advancedOpen,
                                groupModelControls = !draft.isCloud,
                                nodeTitles = draft.nodeTitles,
                                onToggle = { advancedOpen = !advancedOpen },
                                onChange = viewModel::updateValue,
                                onReset = viewModel::resetParameter,
                                rowGroups = state.dynamicGroups,
                                onAddRow = { viewModel.addGroupRow(it.key) },
                                onRemoveRow = { viewModel.removeGroupRow(it.key) },
                            )
                        }
                    }
                    if (textFields.isNotEmpty()) item("prompt-header") {
                        SectionHeader(stringResource(R.string.gen_prompt)) {
                            TextAction(stringResource(R.string.gen_presets), { libraryOpen = true })
                        }
                    }
                    items(textFields, key = { it.key }) { field ->
                        val value = draft.values[field.key] ?: field.value
                        PromptFieldBlock(
                            field = field,
                            value = value,
                            workflowName = draft.workflowName,
                            workflowPath = draft.workflowPath,
                            skills = state.skills,
                            aiBusy = state.aiBusy,
                            running = busy,
                            onEditDefault = if (draft.hasUntouchedPrompt(field)) {
                                { viewModel.beginPromptEdit(field.key, workflowRevision) }
                            } else null,
                            onValueChange = { viewModel.updateValue(field.key, it) },
                            onSkill = { skill -> viewModel.aiExpand(field.key, draft.values[field.key] ?: field.value, skill) },
                        )
                    }

                    if (imageFields.isNotEmpty()) {
                        item("image-header") { SectionHeader(stringResource(R.string.gen_reference_images)) }
                        items(imageFields, key = { it.key }) { field ->
                            val current = draft.values[field.key] ?: field.value
                            ReferenceImageField(
                                label = if (field.referenceRole == ReferenceRole.START_FRAME || field.referenceRole == ReferenceRole.END_FRAME) {
                                    referenceRoleLabel(field.referenceRole)
                                } else field.label,
                                value = current,
                                template = !draft.isCloud && field.key !in draft.values && current.isNotBlank(),
                                workflowRevision = workflowRevision,
                                upload = state.uploads[field.key],
                                visionEnabled = primaryTextKey != null && aiIdle && !busy &&
                                    state.uploads[field.key]?.phase != ImageUploadPhase.UPLOADING,
                                visionBusy = state.aiBusy?.startsWith("vision:") == true,
                                loadPreview = { name -> viewModel.loadInputPreview(name, workflowRevision) },
                                onPick = { resultPickerField = field.key },
                                onClear = { viewModel.updateValue(field.key, "") },
                                onVision = { visionTarget = VisionRequest(primaryTextKey, current, field.label) },
                            )
                        }
                    }

                    for ((header, fields) in listOf(
                        R.string.gen_audio_references to audioFields,
                        R.string.gen_video_references to videoFields,
                    )) {
                        if (fields.isEmpty()) continue
                        item(header) { SectionHeader(stringResource(header)) }
                        items(fields, key = { it.key }) { field ->
                            TimedMediaReferenceField(
                                field = field,
                                value = draft.values[field.key] ?: field.value,
                                cloud = draft.isCloud,
                                formats = draft.cloud?.rule(field.input)?.acceptedMediaTypes.orEmpty(),
                                upload = state.uploads[field.key],
                                running = busy,
                                onPreview = { audioPreview = it },
                                onChange = { viewModel.updateValue(field.key, it) },
                                onPick = {
                                    pendingMediaField = field.key
                                    pendingMediaRevision = workflowRevision
                                    mediaPicker.launch("${field.kind.mediaType}/*")
                                },
                            )
                        }
                    }

                    val footerIssue = state.insight?.blockingIssues?.firstOrNull().takeIf { state.submissionProblem == null }
                    val issues = state.insight?.issues.orEmpty().filterNot { it == footerIssue }
                    if (issues.isNotEmpty()) item("warnings") {
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            for ((blocking, group) in issues.groupBy { it.blocking }) {
                                InfoBanner(
                                    text = group.joinToString("\n") { it.message },
                                    tone = if (blocking) BannerTone.Error else BannerTone.Warning,
                                )
                            }
                        }
                    }

                    if (!draft.isCloud) advancedParameters()
                    item("seed-batch") {
                        SeedBatchCard(
                            seedFields = seedFields,
                            values = draft.values,
                            randomSeed = draft.randomSeed,
                            batchCount = state.batchCount,
                            batchLocalQueue = state.batchLocalQueue,
                            running = busy,
                            batchEnabled = !state.storyboardShot,
                            onToggleRandomSeed = viewModel::toggleRandomSeed,
                            onSeedChange = viewModel::updateValue,
                            onBatchCount = viewModel::setBatchCount,
                            onToggleLocalQueue = viewModel::toggleBatchLocalQueue,
                        )
                    }

                    if (draft.isCloud) advancedParameters()

                    if (appSettings.showProjectLinkPrompt && linkedShot == null && projects.isNotEmpty()) {
                        item("studio-optional-link") {
                            InfoBanner(
                                title = stringResource(R.string.studio_link_optional_title),
                                text = stringResource(R.string.studio_link_optional_hint),
                                tone = BannerTone.Info,
                                actionLabel = stringResource(R.string.studio_link_choose),
                                onAction = { linkProjectId = null; linkPickerOpen = true },
                            )
                        }
                    }
                    linkedShot?.let { linked ->
                        item("studio-linked") {
                            InfoBanner(
                                title = if (linked.shotNumber > 0)
                                    stringResource(R.string.studio_linked_title, linked.projectTitle, linked.shotNumber)
                                else stringResource(R.string.studio_linked_project_title, linked.projectTitle),
                                text = stringResource(R.string.studio_linked_detail),
                                tone = BannerTone.Info,
                                actionLabel = stringResource(R.string.studio_back_to_project),
                                onAction = { onOpenProject(linked.projectId, linked.shotId) },
                            )
                            if (!busy) {
                                if (linked.shotId != null) {
                                    TextAction(stringResource(R.string.studio_save_shot_draft), viewModel::saveDraftToShot)
                                }
                                TextButton(onClick = { viewModel.linkCurrentDraft(null, null) }) {
                                    Text(stringResource(R.string.studio_link_unlink))
                                }
                            }
                        }
                    }
                    task?.preview?.takeIf { task.isActive }?.let { preview ->
                        item("preview") { LivePreview(preview) }
                    }

                    resultsSection(
                        results = results,
                        visibleResults = visibleResults,
                        selected = selectedResult,
                        seedInfo = task?.seedInfo,
                        hasImageFields = imageFields.isNotEmpty(),
                        aiIdle = aiIdle && primaryTextKey != null,
                        actions = ResultActions(
                            onCompare = { compareOpen = true },
                            onView = { viewingResult = it },
                            onSelect = { selectedResult = it },
                            onShare = { shareMedia(context, it) },
                            onSave = { viewModel.saveMedia(it) },
                            onVision = { visionTarget = VisionRequest(primaryTextKey, CloudInputStore.PREFIX + it, resultLabel) },
                            onMakeVideo = { path ->
                                viewModel.prepareCloudVideo(path)?.let { (p, name) -> onOpenCloudVideo(p, name) }
                            },
                            onUseAsReference = { path -> viewModel.offerResultAsReference(path, workflowRevision) },
                        ),
                    )
                }
            }
        }
    }

    if (modelInfoOpen && draft != null) {
        ModalBottomSheet(
            onDismissRequest = { modelInfoOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.gutter, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Text(stringResource(R.string.gen_model_info), style = MaterialTheme.typography.titleMedium)
                Text(draft.workflowName, style = MaterialTheme.typography.titleLarge)
                WorkflowInsightCard(state.insight, draft.cloud?.id, draft.cloud?.description)
                if (draft.notes.isNotEmpty()) {
                    WorkflowNotesCard(draft.notes, notesOpen) { notesOpen = !notesOpen }
                }
                draft.cloud?.referenceUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                    TextAction(stringResource(R.string.gen_provider_reference), onClick = { uriHandler.openUri(url) })
                }
                if (!draft.isCloud) {
                    TextAction(stringResource(R.string.gen_refresh_definition), viewModel::refreshLocalDefinition, enabled = !busy && !importing)
                }
                TextAction(stringResource(R.string.gen_switch_workflow), onClick = {
                    viewModel.chooseAnotherWorkflow()?.let { transfer ->
                        modelInfoOpen = false
                        onSwitchWorkflow(transfer)
                    }
                }, enabled = !busy && !importing)
            }
        }
    }

    draft?.fields?.firstOrNull { it.key == resultPickerField && it.kind == FieldKind.IMAGE }?.let { field ->
        val images by viewModel.resultImages.collectAsState(initial = null)
        val loadError by viewModel.resultLibraryError.collectAsState()
        val batchFields = draft.fields.orderedImages().dropWhile { it.key != field.key }
        ResultImagePicker(
            fieldLabel = field.label,
            images = images,
            libraryError = loadError != null,
            gridState = referenceGrid,
            onPick = { path ->
                viewModel.useLocalResultAsReference(path, fieldKey = field.key, revision = workflowRevision)
            },
            onGallery = { launchImagePicker(listOf(field.key)) { picker.launch("image/*") } },
            onCamera = {
                launchImagePicker(listOf(field.key)) {
                    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                    val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    cameraUri = uri
                    camera.launch(uri)
                }
            },
            onMultiPick = if (batchFields.size > 1 && batchFields.none { state.uploads[it.key]?.phase == ImageUploadPhase.UPLOADING }) {
                { launchImagePicker(batchFields.map { it.key }) { multiPicker.launch("image/*") } }
            } else null,
            onDismiss = { resultPickerField = null },
        )
    }
    state.referenceToPlace?.let { path ->
        AlertDialog(
            onDismissRequest = viewModel::dismissReferencePlacement,
            title = { Text(stringResource(R.string.gen_choose_image_input)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    draft?.fields?.filter { it.kind == FieldKind.IMAGE }?.forEach { field ->
                        TextAction(field.label, onClick = {
                            viewModel.dismissReferencePlacement()
                            viewModel.useLocalResultAsReference(path, fieldKey = field.key, revision = workflowRevision)
                        }, enabled = state.uploads[field.key]?.phase != ImageUploadPhase.UPLOADING)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { DismissAction(stringResource(R.string.action_cancel), viewModel::dismissReferencePlacement) },
        )
    }

    if (linkPickerOpen) {
        val selectedProject = projects.firstOrNull { it.id == linkProjectId }
        AlertDialog(
            onDismissRequest = { linkPickerOpen = false },
            title = { Text(stringResource(R.string.studio_link_choose)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (selectedProject == null) {
                        projects.forEach { project ->
                            TextButton(onClick = { linkProjectId = project.id }) {
                                Text(project.title)
                            }
                        }
                    } else {
                        TextButton(onClick = {
                            viewModel.linkCurrentDraft(selectedProject.id, null)
                            linkPickerOpen = false
                        }) { Text(stringResource(R.string.studio_link_project_level)) }
                        if (draft?.studioLinkableKind != null) {
                            selectedProject.shots.forEachIndexed { index, shot ->
                                TextButton(
                                    onClick = {
                                        viewModel.linkCurrentDraft(selectedProject.id, shot.id)
                                        linkPickerOpen = false
                                    },
                                    enabled = shot.status != "running",
                                ) {
                                    Text(stringResource(R.string.studio_link_shot, index + 1) +
                                        " · " + shot.prompt.take(44))
                                }
                            }
                        }
                        TextButton(onClick = { linkProjectId = null }) {
                            Text(stringResource(R.string.action_back))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { linkPickerOpen = false }) {
                Text(stringResource(R.string.action_cancel))
            } },
        )
    }

    state.aiResult?.let { result ->
        AiResultDialog(
            initial = result.text,
            onDismiss = viewModel::dismissAiResult,
            onReplace = { viewModel.applyAi(true, it) },
            onAppend = { viewModel.applyAi(false, it) },
        )
    }
    if (libraryOpen) ModalBottomSheet(
        onDismissRequest = { libraryOpen = false },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        PromptLibrarySheetContent(
            presets = state.filteredPresets,
            query = state.presetQuery,
            onQuery = viewModel::setPresetQuery,
            onApply = { preset, mode -> viewModel.applyPreset(preset, mode); libraryOpen = false },
            onDelete = viewModel::deletePreset,
            onToggleFavorite = viewModel::togglePresetFavorite,
            onUpdateMeta = viewModel::updatePresetMeta,
            onSaveCurrent = viewModel::saveCurrentPreset,
            onSaveWorkflow = viewModel::saveCurrentWorkflowPreset,
            onExport = viewModel::exportPresets,
            onImport = viewModel::importPresets,
        )
    }
    if (compareOpen) CompareDialog(results) { compareOpen = false }
    audioPreview?.let { path ->
        MediaViewerDialog(
            path = path,
            onClose = { audioPreview = null },
            onShare = { shareMedia(context, path) },
        )
    }
    viewingResult?.let { path ->
        ResultMediaViewer(
            paths = results.map { it.localPath },
            initialPath = path,
            onClose = { viewingResult = null },
            onSave = viewModel::saveMedia,
            onShare = { shareMedia(context, it) },
            onUseImage = if (draft?.fields?.any { it.kind == FieldKind.IMAGE } == true) { image ->
                viewingResult = null
                viewModel.offerResultAsReference(image, workflowRevision)
            } else null,
            saveFeedback = saveFeedback,
        )
    }
    visionTarget?.let { target ->
        VisionInstructionDialog(
            targetLabel = target.label,
            fields = draft?.fields.orEmpty().filter { it.supportsPromptSkills() && !it.looksLikeNegativePrompt() },
            initialKey = target.fieldKey,
            onDismiss = { visionTarget = null },
            onRun = { fieldKey, instruction ->
                viewModel.visionRewrite(fieldKey, target.imageValue, instruction)
                visionTarget = null
            },
        )
    }
    cloudCancelTaskId?.let { taskId ->
        CancelCloudTaskDialog(
            onConfirm = {
                cloudCancelTaskId = null
                viewModel.cancelActiveTask(taskId)
            },
            onDismiss = { cloudCancelTaskId = null },
        )
    }
}

private fun List<PromptField>.orderedImages(): List<PromptField> = filter { it.kind == FieldKind.IMAGE }.sortedBy {
    when (it.referenceRole) {
        ReferenceRole.START_FRAME -> 0
        ReferenceRole.END_FRAME -> 1
        else -> 2
    }
}
