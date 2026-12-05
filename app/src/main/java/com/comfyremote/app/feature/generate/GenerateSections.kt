package com.comfyremote.app.feature.generate

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.comfyremote.app.ui.components.IrisSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.comfyremote.app.AiSkillDef
import com.comfyremote.app.DynamicGroup
import com.comfyremote.app.PromptField
import com.comfyremote.app.R
import com.comfyremote.app.data.generation.ErrorKind
import com.comfyremote.app.data.generation.GenerationPhase
import com.comfyremote.app.data.generation.GenerationTask
import com.comfyremote.app.data.repository.WorkflowInsight
import com.comfyremote.app.data.repository.WorkflowInsights
import com.comfyremote.app.ui.AppStrings
import com.comfyremote.app.ui.IrisType
import com.comfyremote.app.ui.Sizes
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.BottomActionBar
import com.comfyremote.app.ui.components.CollapsibleCard
import com.comfyremote.app.ui.components.IrisCard
import com.comfyremote.app.ui.components.IrisChip
import com.comfyremote.app.ui.components.IrisDivider
import com.comfyremote.app.ui.components.IrisProgressBar
import com.comfyremote.app.ui.components.IrisPrimaryButton
import com.comfyremote.app.ui.components.IrisTextField
import com.comfyremote.app.ui.components.irisTextFieldColors
import com.comfyremote.app.ui.components.StatusChip
import com.comfyremote.app.ui.components.Stepper
import com.comfyremote.app.ui.components.TextAction

/* Stateless building blocks of the Generate screen. Each takes plain values and callbacks. */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GenerationActionBar(
    state: GenerateUiState,
    task: GenerationTask?,
    keyboardVisible: Boolean,
    onGenerate: () -> Unit,
    onViewResults: (() -> Unit)?,
    onOpenTask: (() -> Unit)?,
    onCancel: (() -> Unit)?,
) {
    val running = task?.isActive == true
    val cloud = task != null && task.request.provider != "comfyui"
    val cancelling = state.cancelling || task?.phase == GenerationPhase.CANCELLING
    val importing = state.uploads.values.any { it.phase == ImageUploadPhase.UPLOADING }
    val blocker = state.insight?.blockingIssues?.firstOrNull()?.message
    val readyToGenerate = !running && !cancelling && state.submissionPhase == null && !importing && blocker == null
    val readyToView = onViewResults != null && !running && !cancelling && state.submissionPhase == null
    val taskFailed = task?.phase == GenerationPhase.FAILED
    val resumeTracking = task?.canResumeTracking == true
    val trackingInterrupted = task?.trackingInterrupted == true
    val label = when {
        state.submissionPhase == SubmissionPhase.CONFIRMING -> stringResource(R.string.gen_waiting_confirmation)
        state.submissionPhase == SubmissionPhase.PREPARING -> stringResource(R.string.phase_preparing)
        state.submissionPhase == SubmissionPhase.SUBMITTING -> stringResource(R.string.gen_submitting)
        cancelling -> stringResource(if (cloud) R.string.gen_stopping_tracking else R.string.phase_cancelling)
        running && trackingInterrupted -> stringResource(R.string.tasks_connection_lost)
        running && task.localPending -> stringResource(R.string.phase_local_pending)
        running && task.downloadingResults -> stringResource(R.string.gen_receiving_results)
        running && (task.phase == GenerationPhase.PREPARING || task.phase == GenerationPhase.QUEUEING) ->
            stringResource(R.string.gen_submitting)
        running && task.phase == GenerationPhase.QUEUED && task.queuePosition != null ->
            stringResource(R.string.gen_queue_position, task.queuePosition)
        running && task.executionConfirmed -> stringResource(R.string.gen_generating)
        running -> stringResource(R.string.gen_server_accepted)
        readyToView -> stringResource(R.string.gen_view_results)
        importing -> stringResource(R.string.gen_reference_processing)
        resumeTracking -> stringResource(R.string.tasks_recover)
        taskFailed -> stringResource(R.string.action_retry)
        state.batchCount > 1 -> stringResource(R.string.gen_generate_batch, state.batchCount)
        else -> stringResource(R.string.gen_generate)
    }
    val problem = if (resumeTracking || trackingInterrupted) stringResource(R.string.tasks_connection_lost_detail)
        else state.submissionProblem ?: blocker ?: task?.error?.let { error ->
        error.message.lineSequence().firstOrNull { it.isNotBlank() } ?: errorKindLabel(error.kind)
    }
    val taskNote = when {
        task?.phase == GenerationPhase.CANCELLED -> {
            stringResource(if (cloud) R.string.gen_tracking_stopped else R.string.phase_cancelled)
        }
        task?.batchIndex != null && running -> stringResource(R.string.gen_batch_position, task.batchIndex, task.batchSize ?: task.batchIndex)
        task?.phase == GenerationPhase.SUCCEEDED && onViewResults == null -> stringResource(R.string.gen_no_task_media)
        else -> task?.recoveryNote?.takeUnless { task.localPending }
    }
    val secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant
    val buttonHeight = Sizes.primaryButton * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val feedbackHeight = (if (keyboardVisible) 24.dp else 48.dp) * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    BottomActionBar {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().height(feedbackHeight)) {
                Row(Modifier.fillMaxWidth().align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                    val feedback = problem ?: taskNote.takeIf { state.submissionPhase == null }
                    Box(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                            color = if (problem != null && !trackingInterrupted && !resumeTracking) MaterialTheme.colorScheme.error else secondaryColor,
                            maxLines = if (keyboardVisible) 1 else 2, overflow = TextOverflow.Ellipsis) }
                    }
                    if (!keyboardVisible) {
                        if (onCancel != null && running) IconButton(onCancel, enabled = !cancelling) {
                            Icon(Icons.Outlined.Close, stringResource(if (cloud) R.string.gen_stop_tracking else R.string.gen_cancel_generation), tint = secondaryColor)
                        }
                        if (readyToView) IconButton(onGenerate, enabled = readyToGenerate) {
                            Icon(Icons.Outlined.Replay, stringResource(R.string.gen_rerun), tint = secondaryColor)
                        }
                        if (onOpenTask != null) IconButton(onOpenTask) {
                            Icon(Icons.Outlined.ReceiptLong, stringResource(R.string.gen_open_task), tint = secondaryColor)
                        }
                    }
                }
                if (!keyboardVisible) task?.progress?.takeIf {
                    running && task.executionConfirmed && !task.downloadingResults && !trackingInterrupted
                }?.let { progress ->
                    IrisProgressBar(progress, modifier = Modifier.align(Alignment.BottomCenter).progressSemantics(progress))
                }
            }
            IrisPrimaryButton(
                text = label,
                onClick = if (readyToView) requireNotNull(onViewResults) else onGenerate,
                enabled = readyToView || readyToGenerate || resumeTracking,
                icon = Icons.Outlined.AutoAwesome.takeIf { readyToGenerate && !readyToView && !resumeTracking },
                height = buttonHeight,
                animateLabel = true,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkflowInsightCard(
    insight: WorkflowInsight?,
    workflowId: String? = null,
    workflowDescription: String? = null,
) {
    IrisCard {
        workflowId?.takeIf(String::isNotBlank)?.let {
            Text(
                stringResource(R.string.gen_workflow_id, it),
                style = IrisType.metaSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        workflowDescription?.takeIf(String::isNotBlank)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val capabilities = insight?.capabilities.orEmpty()
        if (capabilities.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                capabilities.forEach { StatusChip(it.label) }
            }
        }
    }
}

@Composable
internal fun WorkflowNotesCard(notes: List<String>, expanded: Boolean, onToggle: () -> Unit) {
    CollapsibleCard(title = stringResource(R.string.gen_notes), expanded = expanded, onToggle = onToggle) {
        notes.forEach {
            Text(stripMarkdown(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun LivePreview(preview: Bitmap) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.gen_live_preview).uppercase(),
            style = IrisType.overline,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Image(
            preview.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentScale = ContentScale.FillWidth,
        )
    }
}

@Composable
internal fun PromptFieldBlock(
    field: PromptField,
    value: String,
    workflowName: String,
    workflowPath: String,
    skills: List<AiSkillDef>,
    aiBusy: String?,
    running: Boolean,
    onEditDefault: (() -> Unit)?,
    onValueChange: (String) -> Unit,
    onSkill: (AiSkillDef) -> Unit,
) {
    var editor by rememberSaveable(field.key, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(value)) }
    var expanded by rememberSaveable(field.key) { mutableStateOf(false) }
    val display = if (editor.text == value) editor else TextFieldValue(value, editor.selection)
    fun change(next: TextFieldValue) {
        editor = next
        if (next.text != value) onValueChange(next.text)
    }
    val prompt = field.supportsPromptSkills()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PromptTextInput(
            value = display,
            label = field.label,
            placeholder = if (prompt && !field.looksLikeNegativePrompt()) stringResource(R.string.gen_prompt_example) else null,
            lineCount = if (field.multiline) 4 else 1,
            onEditDefault = onEditDefault,
            onValueChange = ::change,
            modifier = Modifier.fillMaxWidth(),
        )
        if (prompt) {
            val ordered = remember(workflowName, workflowPath, skills) {
                AiSkillDef.recommendedOrder(skills.filter { it.id != AiSkillDef.DEFAULT_VISION_ID }, "$workflowName $workflowPath")
            }
            val primary = ordered.take(2)
            val rest = ordered.drop(2)
            val enabled = aiBusy == null && !running
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    primary.forEach { skill ->
                        IrisChip(
                            label = skill.label, selected = false, onClick = { onSkill(skill) },
                            enabled = enabled, leadingIcon = Icons.Outlined.AutoAwesome,
                            loading = aiBusy == "${field.key}|${skill.id}",
                        )
                    }
                    if (rest.isNotEmpty()) {
                        var more by remember { mutableStateOf(false) }
                        Box {
                            IrisChip(
                                label = stringResource(R.string.action_more), selected = false, onClick = { more = true },
                                enabled = enabled, leadingIcon = Icons.Outlined.ExpandMore,
                                loading = aiBusy != null && rest.any { aiBusy == "${field.key}|${it.id}" },
                            )
                            DropdownMenu(more, { more = false }) {
                                rest.forEach { skill ->
                                    DropdownMenuItem(text = { Text(skill.label) }, onClick = { more = false; onSkill(skill) })
                                }
                            }
                        }
                    }
                }
                IconButton(onClick = { expanded = true }) {
                    Icon(Icons.Outlined.OpenInFull, stringResource(R.string.gen_prompt_expand))
                }
            }
        }
    }
    if (expanded) Dialog(onDismissRequest = { expanded = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 550.dp).imePadding().padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(field.label, style = MaterialTheme.typography.titleMedium)
                PromptTextInput(display, field.label, null, null, onEditDefault, ::change, Modifier.weight(1f).fillMaxWidth())
                TextAction(stringResource(R.string.gen_prompt_done), { expanded = false }, Modifier.align(Alignment.End))
            }
        }
    }
}

@Composable
private fun PromptTextInput(
    value: TextFieldValue,
    label: String,
    placeholder: String?,
    lineCount: Int?,
    onEditDefault: (() -> Unit)?,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier,
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val editDefault by rememberUpdatedState(onEditDefault)
    val editGesture = if (onEditDefault != null) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val tap = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation(PointerEventPass.Initial)
                }
                // The text field still handles the same tap and opens the keyboard.
                if (tap != null) editDefault?.invoke()
            }
        }.semantics {
            onClick {
                editDefault?.invoke()
                requester.requestFocus()
                keyboard?.show()
                true
            }
        }
    } else Modifier
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) } },
        minLines = lineCount ?: 1,
        maxLines = lineCount ?: Int.MAX_VALUE,
        modifier = modifier.focusRequester(requester).then(editGesture),
        colors = irisTextFieldColors(filled = false),
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
    )
}

/** Seed and batch controls in a single card. */
@Composable
internal fun SeedBatchCard(
    seedFields: List<PromptField>,
    values: Map<String, String>,
    randomSeed: Boolean,
    batchCount: Int,
    batchLocalQueue: Boolean,
    running: Boolean,
    batchEnabled: Boolean = true,
    onToggleRandomSeed: () -> Unit,
    onSeedChange: (key: String, value: String) -> Unit,
    onBatchCount: (Int) -> Unit,
    onToggleLocalQueue: () -> Unit,
) {
    IrisCard {
        if (seedFields.isNotEmpty()) {
            ControlRow(stringResource(R.string.gen_random_seed)) {
                IrisSwitch(checked = randomSeed, onCheckedChange = { onToggleRandomSeed() })
            }
            if (!randomSeed) seedFields.forEach { field ->
                IrisTextField(
                    value = values[field.key] ?: field.value,
                    onValueChange = { onSeedChange(field.key, it.filter(Char::isDigit)) },
                    label = field.label,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IrisDivider(Modifier.padding(vertical = 2.dp))
        }
        if (batchEnabled) {
            ControlRow(stringResource(R.string.gen_batch)) {
                Stepper(value = batchCount, onChange = onBatchCount, range = 1..16, enabled = !running)
            }
            ControlRow(stringResource(R.string.gen_local_queue)) {
                IrisSwitch(
                    checked = batchLocalQueue,
                    onCheckedChange = { onToggleLocalQueue() },
                    enabled = batchCount > 1 && !running,
                )
            }
            if (batchCount > 1 && !randomSeed) {
                Text(
                    stringResource(R.string.gen_batch_seed_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ControlRow(title: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
internal fun AdvancedParamsCard(
    fields: List<PromptField>,
    values: Map<String, String>,
    expanded: Boolean,
    groupModelControls: Boolean,
    nodeTitles: Map<String, String>,
    onToggle: () -> Unit,
    onChange: (key: String, value: String) -> Unit,
    onReset: (key: String) -> Unit,
    rowGroups: Collection<DynamicGroup> = emptySet(),
    onAddRow: ((DynamicGroup) -> Unit)? = null,
    onRemoveRow: ((DynamicGroup) -> Unit)? = null,
) {
    val models = if (groupModelControls) fields.filter(WorkflowInsights::isModelSelection) else emptyList()
    val samplers = if (groupModelControls) fields.filter { it.input in setOf("sampler_name", "scheduler") } else emptyList()
    val modelNodes = models.mapTo(linkedSetOf(), PromptField::nodeId)
    rowGroups.filter { group -> group.template.keys.any { it.contains("lora", ignoreCase = true) } }
        .mapTo(modelNodes, DynamicGroup::nodeId)
    val samplingNodes = samplers.mapTo(linkedSetOf(), PromptField::nodeId)
    val coreNodes = modelNodes + samplingNodes
    val hasModelControls = coreNodes.isNotEmpty()
    val modified = fields.filter { field -> values[field.key]?.let { it != field.value } == true }
    val summary = if (hasModelControls && !expanded) {
        val base = models.firstOrNull { model ->
            model.input in setOf("ckpt_name", "checkpoint", "checkpoint_name", "unet_name", "model_name")
        }?.let { values[it.key] ?: it.value }?.takeIf(String::isNotBlank)
        val loras = models.count { model ->
            if (!model.input.substringAfterLast('.').contains("lora", ignoreCase = true)) return@count false
            val name = values[model.key] ?: model.value
            val enabled = fields.firstOrNull { field ->
                field.nodeId == model.nodeId && field.input == model.input.substringBeforeLast('.', "") + ".enabled"
            }?.let { values[it.key] ?: it.value }
            name.isNotBlank() && !name.equals("none", ignoreCase = true) &&
                !enabled.equals("false", ignoreCase = true) && enabled != "0"
        }
        val sampler = samplers.asSequence().filter { it.input == "sampler_name" }
            .map { values[it.key] ?: it.value }.filter(String::isNotBlank).distinct().joinToString(" / ")
            .takeIf(String::isNotBlank)
        listOfNotNull(
            base?.let { stringResource(R.string.gen_param_base_summary, it.substringAfterLast('/').substringAfterLast('\\')) },
            if (loras > 0) stringResource(R.string.gen_param_lora_summary, loras) else null,
            sampler?.let { stringResource(R.string.gen_param_sampler_summary, it) },
        ).joinToString(" · ").ifBlank { null }
    } else null
    CollapsibleCard(
        title = stringResource(if (hasModelControls) R.string.gen_advanced_model_parameters else R.string.gen_advanced),
        expanded = expanded,
        onToggle = onToggle,
        summary = listOfNotNull(summary, modified.takeIf { it.isNotEmpty() }?.let {
            pluralStringResource(R.plurals.gen_param_changes, it.size, it.size)
        }).joinToString(" · ").ifBlank { null },
    ) {
        var resetMenu by remember { mutableStateOf(false) }
        Box {
            TextAction(stringResource(R.string.gen_reset_parameter), onClick = { resetMenu = true }, enabled = modified.isNotEmpty())
            DropdownMenu(resetMenu, { resetMenu = false }) {
                modified.forEach { field ->
                    DropdownMenuItem(text = { Text(field.label) }, onClick = { resetMenu = false; onReset(field.key) })
                }
            }
        }
        val nodeOrder = coreNodes + fields.map(PromptField::nodeId) + rowGroups.map(DynamicGroup::nodeId)
        ParameterGroups(nodeOrder, nodeTitles, fields, values, onChange, rowGroups, onAddRow, onRemoveRow)
    }
}

@Composable
private fun ParameterGroups(
    nodeOrder: Set<String>,
    nodeTitles: Map<String, String>,
    fields: List<PromptField>,
    values: Map<String, String>,
    onChange: (String, String) -> Unit,
    rowGroups: Collection<DynamicGroup> = emptySet(),
    onAddRow: ((DynamicGroup) -> Unit)? = null,
    onRemoveRow: ((DynamicGroup) -> Unit)? = null,
) {
    val byNode = fields.groupBy(PromptField::nodeId)
    val groupsByNode = rowGroups.groupBy(DynamicGroup::nodeId)
    nodeOrder.forEach { id ->
        val group = byNode[id].orEmpty()
        val dynamicGroups = groupsByNode[id].orEmpty()
        if (nodeOrder.size > 1 || group.isEmpty()) {
            val title = nodeTitles[id]?.takeIf { it.isNotBlank() && it != "null" }
                ?: group.firstOrNull()?.label?.substringBefore(" · ")
                ?: dynamicGroups.first().title
            Text(
                "$title · #$id",
                style = MaterialTheme.typography.titleSmall,
            )
        }
        group.forEach { field -> ParamField(field, values[field.key] ?: field.value) { onChange(field.key, it) } }
        // The row controls sit right below the rows they change.
        dynamicGroups.forEach { GroupRows(it, onAddRow, onRemoveRow) }
    }
}

/** Row count of a repeatable group such as a LoRA stack, with the actions that change it. */
@Composable
private fun GroupRows(
    group: DynamicGroup,
    onAddRow: ((DynamicGroup) -> Unit)?,
    onRemoveRow: ((DynamicGroup) -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Spacing.xs, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pluralStringResource(R.plurals.gen_group_rows, group.rows, group.heading, group.rows),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        // Rows saved in the workflow stay; a LoRA the user no longer wants can be switched off.
        if (onRemoveRow != null && group.addedRows > 0) {
            TextAction(
                stringResource(R.string.gen_group_remove_row),
                onClick = { onRemoveRow(group) },
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (onAddRow != null && group.canAddRows) {
            TextAction(stringResource(R.string.gen_group_add_row), onClick = { onAddRow(group) })
        }
    }
}

internal fun audioDisplayName(value: String): String =
    value.substringAfterLast('/').substringAfterLast(':').ifBlank { value }

fun errorKindLabel(kind: ErrorKind): String = when (kind) {
    ErrorKind.EXECUTION -> AppStrings.get(R.string.error_execution)
    ErrorKind.CONNECTION -> AppStrings.get(R.string.error_connection)
    ErrorKind.PROMPT_VALIDATION -> AppStrings.get(R.string.error_validation)
    ErrorKind.TIMEOUT -> AppStrings.get(R.string.error_timeout)
    ErrorKind.DOWNLOAD -> AppStrings.get(R.string.error_download)
    ErrorKind.CANCELLED -> AppStrings.get(R.string.error_cancelled)
    ErrorKind.UNKNOWN -> AppStrings.get(R.string.error_unknown)
}
