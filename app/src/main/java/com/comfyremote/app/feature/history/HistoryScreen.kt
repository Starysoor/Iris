package com.comfyremote.app.feature.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.FieldKind
import com.comfyremote.app.R
import com.comfyremote.app.data.reference.ReferenceRole
import com.comfyremote.app.data.project.ProjectMediaLinks
import com.comfyremote.app.data.repository.DraftTransfer
import com.comfyremote.app.feature.generate.ResultMediaViewer
import com.comfyremote.app.feature.generate.ThumbnailOrigin
import com.comfyremote.app.feature.generate.isAudioPath
import com.comfyremote.app.feature.generate.shareMedia
import com.comfyremote.app.feature.generate.windowOriginOnScreen
import com.comfyremote.app.feature.project.referenceRoleLabel
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.EmptyState
import com.comfyremote.app.ui.components.InfoBanner
import com.comfyremote.app.ui.components.BannerTone
import com.comfyremote.app.ui.components.IrisChip
import com.comfyremote.app.ui.components.IrisScaffold
import com.comfyremote.app.ui.components.IrisTextField
import com.comfyremote.app.ui.components.LargeTopBar
import com.comfyremote.app.ui.components.TextAction
import kotlinx.coroutines.launch

private enum class ShotOutputAction { TAKE, TAKE_AND_TIMELINE, FIRST_FRAME, LAST_FRAME }

private data class ShotOutputSelection(
    val item: HistoryItem, val path: String, val projectId: String, val action: ShotOutputAction,
)

@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onReuse: (DraftTransfer) -> Unit,
    onOpenProject: (HistoryViewModel.LinkedResult) -> Unit,
    onCreate: () -> Unit,
    onBack: () -> Unit,
) {
    val history by viewModel.items.collectAsState()
    val allHistory by viewModel.allItems.collectAsState()
    val historyLoadError by viewModel.historyLoadError.collectAsState()
    val query by viewModel.query.collectAsState()
    val favoritesOnly by viewModel.favoritesOnly.collectAsState()
    val message by viewModel.message.collectAsState()
    val saveFeedback by viewModel.saveFeedback.collectAsState()
    val storyboardProjects by viewModel.storyboardProjects.collectAsState()
    val linkedResult by viewModel.linkedResult.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingMediaItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingMediaPath by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingFromGrid by rememberSaveable { mutableStateOf(false) }
    var thumbnailOrigin by remember { mutableStateOf<ThumbnailOrigin?>(null) }
    var originCovered by remember { mutableStateOf(false) }
    var controlsBottom by remember { mutableStateOf<Float?>(null) }
    val anchoredPreview = viewingFromGrid && viewingMediaPath?.let { !isAudioPath(it) } == true
    val gridState = rememberLazyGridState()
    var projectPicker by remember { mutableStateOf<Pair<HistoryItem, String>?>(null) }
    var rolePicker by remember { mutableStateOf<Triple<HistoryItem, String, String>?>(null) }
    var actionPicker by remember { mutableStateOf<Triple<HistoryItem, String, String>?>(null) }
    var shotPicker by remember { mutableStateOf<ShotOutputSelection?>(null) }
    val context = LocalContext.current
    val view = LocalView.current
    fun startSelection(ids: Set<String> = emptySet()) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        selected = ids
        selecting = true
    }
    fun toggleFavorite(item: HistoryItem) {
        viewModel.toggleFavorite(item.id)
        if (favoritesOnly && item.favorite) scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(context.getString(R.string.history_favorite_removed),
                actionLabel = context.getString(R.string.action_undo), withDismissAction = true)
            if (result == SnackbarResult.ActionPerformed) viewModel.restoreFavorite(item.id)
        }
    }
    fun closeMedia() {
        viewingMediaItemId = null
        viewingMediaPath = null
        viewingFromGrid = false
        thumbnailOrigin = null
        originCovered = false
    }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); viewModel.clearMessage() } }
    LaunchedEffect(linkedResult) {
        linkedResult?.let { linked ->
            val actionLabel = when (linked.destination) {
                HistoryViewModel.ProjectDestination.ASSETS -> R.string.history_open_project_assets
                HistoryViewModel.ProjectDestination.SHOT -> R.string.history_open_project_shot
                HistoryViewModel.ProjectDestination.TIMELINE -> R.string.history_open_project_timeline
            }
            val action = snackbar.showSnackbar(
                message = linked.description,
                actionLabel = context.getString(actionLabel),
                withDismissAction = true,
            )
            if (action == SnackbarResult.ActionPerformed) onOpenProject(linked)
            viewModel.clearLinkedResult()
        }
    }
    BackHandler {
        when {
            viewingMediaPath != null -> closeMedia()
            selecting -> {
                selecting = false
                selected = emptySet()
            }
            else -> onBack()
        }
    }

    IrisScaffold(
        modifier = Modifier.onGloballyPositioned { coordinates ->
            controlsBottom = coordinates.boundsInWindow().bottom + view.windowOriginOnScreen().y
        },
        snackbarHostState = snackbar,
        topBar = {
            if (selecting) {
                LargeTopBar(
                    title = stringResource(R.string.history_selected, selected.size),
                    actions = {
                        TextAction(stringResource(R.string.history_select_all), onClick = { selected = history.map { it.id }.toSet() })
                        IconButton(
                            onClick = { viewModel.deleteMany(selected); selecting = false; selected = emptySet() },
                            enabled = selected.isNotEmpty(),
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                stringResource(R.string.action_delete),
                                tint = if (selected.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { selecting = false; selected = emptySet() }) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.action_close))
                        }
                    },
                )
            } else {
                LargeTopBar(
                    title = stringResource(R.string.nav_results),
                    subtitle = pluralStringResource(R.plurals.history_count, history.size, history.size),
                    actions = {
                        if (history.isNotEmpty() || query.isNotBlank()) {
                            TextAction(stringResource(R.string.history_select), onClick = { startSelection() })
                        }
                    },
                )
            }
        },
    ) { pad ->
        HistoryGrid(gridState, anchoredPreview, Modifier.padding(pad).fillMaxSize()) {
            if (historyLoadError != null) {
                item(key = "storage-error", span = { GridItemSpan(maxLineSpan) }) {
                    InfoBanner(text = stringResource(R.string.history_storage_unreadable), tone = BannerTone.Error)
                }
            }
            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                IrisTextField(
                    value = query,
                    onValueChange = viewModel::setQuery,
                    placeholder = stringResource(R.string.history_search),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    IrisChip(
                        label = stringResource(R.string.history_favorites),
                        selected = favoritesOnly,
                        onClick = viewModel::toggleFavoritesOnly,
                        leadingIcon = if (favoritesOnly) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    )
                }
            }
            if (history.isEmpty() && historyLoadError == null) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    val filtered = query.isNotBlank() || favoritesOnly
                    EmptyState(
                        title = stringResource(if (filtered) R.string.history_no_match else R.string.history_empty),
                        icon = Icons.Outlined.PhotoLibrary,
                        action = {
                            TextAction(stringResource(if (filtered) R.string.action_clear_filters else R.string.nav_create),
                                if (filtered) viewModel::clearFilters else onCreate)
                        },
                    )
                }
            } else {
                items(history, key = { it.id }) { item ->
                    HistoryTile(
                        item = item,
                        selecting = selecting,
                        selected = item.id in selected,
                        hideThumbnail = item.id == viewingMediaItemId && originCovered,
                        onOpen = { origin ->
                            val path = item.images.firstOrNull()
                            if (path == null) viewingId = item.id
                            else {
                                viewingMediaItemId = item.id
                                viewingMediaPath = path
                                viewingFromGrid = true
                                thumbnailOrigin = origin
                            }
                        },
                        onDetails = { viewingId = item.id },
                        onToggle = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                        onStartSelect = { startSelection(setOf(item.id)) },
                        onReuse = { viewModel.prepareReuse(item)?.let(onReuse) },
                        onFavorite = { toggleFavorite(item) },
                        onDelete = { viewModel.delete(item.id) },
                    )
                }
            }
        }
    }

    val viewing = viewingId?.let { id -> allHistory.firstOrNull { it.id == id } }
    viewing?.let { item ->
        HistoryDetailDialog(
            item = item,
            serverLabel = viewModel.serverLabel(item.serverUrl),
            onClose = { viewingId = null },
            onSave = viewModel::saveMedia,
            saveFeedback = saveFeedback,
            onShare = { shareMedia(context, it) },
            onContinue = { path ->
                viewModel.prepareReference(item, path)?.let(onReuse)
                viewingId = null
            },
            onGenerateVideo = { path ->
                viewModel.prepareVideo(item, path)?.let(onReuse)
                viewingId = null
            },
            onOpenMedia = { path ->
                viewingMediaItemId = item.id
                viewingMediaPath = path
            },
            onBookmark = { viewModel.bookmark(item) },
            onReuse = { viewModel.prepareReuse(item)?.let(onReuse); viewingId = null },
            onFavorite = { toggleFavorite(item) },
            onSetTags = { viewModel.setTags(item.id, it) },
            onAddToProject = { path ->
                projectPicker = item to path
                viewingId = null
            },
        )
    }

    projectPicker?.let { (item, path) ->
        AlertDialog(
            onDismissRequest = { projectPicker = null },
            title = { Text(stringResource(R.string.history_choose_project)) },
            text = {
                if (storyboardProjects.isEmpty()) {
                    Text(stringResource(R.string.history_no_projects))
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        storyboardProjects.forEach { project ->
                            TextButton(onClick = {
                                actionPicker = Triple(item, path, project.id)
                                projectPicker = null
                            }) { Text(project.title) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { projectPicker = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    actionPicker?.let { (item, path, projectId) ->
        val kind = ProjectMediaLinks.kind(path)
        AlertDialog(
            onDismissRequest = { actionPicker = null },
            title = { Text(stringResource(R.string.studio_history_pick_action)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        rolePicker = Triple(item, path, projectId)
                        actionPicker = null
                    }) { Text(stringResource(R.string.studio_history_as_asset)) }
                    if (kind == ProjectMediaLinks.Kind.VIDEO) {
                        TextButton(onClick = {
                            shotPicker = ShotOutputSelection(item, path, projectId, ShotOutputAction.TAKE)
                            actionPicker = null
                        }) { Text(stringResource(R.string.studio_history_as_take)) }
                        TextButton(onClick = {
                            shotPicker = ShotOutputSelection(item, path, projectId, ShotOutputAction.TAKE_AND_TIMELINE)
                            actionPicker = null
                        }) { Text(stringResource(R.string.studio_history_as_take_and_timeline)) }
                    }
                    if (kind == ProjectMediaLinks.Kind.IMAGE) {
                        TextButton(onClick = {
                            shotPicker = ShotOutputSelection(item, path, projectId, ShotOutputAction.FIRST_FRAME)
                            actionPicker = null
                        }) { Text(stringResource(R.string.proj_shot_set_first_frame)) }
                        TextButton(onClick = {
                            shotPicker = ShotOutputSelection(item, path, projectId, ShotOutputAction.LAST_FRAME)
                            actionPicker = null
                        }) { Text(stringResource(R.string.proj_shot_set_last_frame)) }
                    }
                    if (ProjectMediaLinks.track(path) != null) {
                        TextButton(onClick = {
                            viewModel.addToProjectTimeline(projectId, item, path)
                            actionPicker = null
                        }) { Text(stringResource(R.string.studio_history_as_timeline)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { actionPicker = null }) {
                Text(stringResource(R.string.action_cancel))
            } },
        )
    }

    shotPicker?.let { (item, path, projectId, action) ->
        val project = storyboardProjects.firstOrNull { it.id == projectId }
        AlertDialog(
            onDismissRequest = { shotPicker = null },
            title = { Text(stringResource(R.string.studio_history_pick_shot)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    project?.shots?.forEachIndexed { index, shot ->
                        TextButton(
                            onClick = {
                                when (action) {
                                    ShotOutputAction.TAKE -> viewModel.attachAsTake(projectId, shot.id, item, path)
                                    ShotOutputAction.TAKE_AND_TIMELINE ->
                                        viewModel.attachAsTake(projectId, shot.id, item, path, addToTimeline = true)
                                    ShotOutputAction.FIRST_FRAME, ShotOutputAction.LAST_FRAME ->
                                        viewModel.attachAsFrame(projectId, shot.id, item, path, first = action == ShotOutputAction.FIRST_FRAME)
                                }
                                shotPicker = null
                            },
                            enabled = shot.status != "running",
                        ) {
                            Text("${index + 1}. " + shot.prompt.take(55).ifBlank { "#${index + 1}" })
                        }
                    }
                    if (project?.shots.isNullOrEmpty()) {
                        Text(stringResource(R.string.studio_next_add_shots))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { shotPicker = null }) {
                Text(stringResource(R.string.action_cancel))
            } },
        )
    }

    rolePicker?.let { (item, path, projectId) ->
        AlertDialog(
            onDismissRequest = { rolePicker = null },
            title = { Text(stringResource(R.string.history_choose_role)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReferenceRole.entries.forEach { role ->
                        TextButton(onClick = {
                            viewModel.addToProject(projectId, role, path, item.wfName)
                            rolePicker = null
                        }) { Text(referenceRoleLabel(role)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { rolePicker = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    val mediaItem = allHistory.firstOrNull { it.id == viewingMediaItemId }
    viewingMediaPath?.let { path ->
        if (mediaItem == null || path !in mediaItem.images) {
            LaunchedEffect(path, mediaItem) { closeMedia() }
        } else {
            val entries = mediaItem.batchId?.let { batchId ->
                allHistory.filter { it.batchId == batchId }.sortedBy { it.batchIndex }
            } ?: listOf(mediaItem)
            val availablePaths = entries.flatMap { it.images }.distinct()
            val pathsAtOpen = remember(mediaItem.id, path) { availablePaths }
            val canReuse = mediaItem.wfPath.isNotBlank() &&
                (mediaItem.fields.isEmpty() || mediaItem.fields.any { it.kind == FieldKind.IMAGE })
            if (pathsAtOpen.any { it !in availablePaths }) {
                LaunchedEffect(path, availablePaths) { closeMedia() }
            } else ResultMediaViewer(
                paths = pathsAtOpen,
                initialPath = path,
                transparentBackdrop = anchoredPreview,
                thumbnailOrigin = thumbnailOrigin,
                onOriginCovered = { originCovered = true },
                controlsBottomOnScreen = controlsBottom.takeIf { anchoredPreview },
                onClose = ::closeMedia,
                onSave = viewModel::saveMedia,
                onShare = { shareMedia(context, it) },
                onOpenDetails = { image -> viewingId = entries.firstOrNull { image in it.images }?.id },
                onAddToProject = { media -> entries.firstOrNull { media in it.images }?.let { projectPicker = it to media } },
                onUseImage = if (canReuse) { image ->
                    val owner = entries.first { image in it.images }
                    viewModel.prepareReference(owner, image)?.let { transfer ->
                        closeMedia()
                        viewingId = null
                        onReuse(transfer)
                    }
                } else null,
                saveFeedback = saveFeedback,
            )
        }
    }
}

@Composable
private fun HistoryGrid(state: LazyGridState, previewOpen: Boolean, modifier: Modifier, content: LazyGridScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        val tileWidth = if (maxWidth >= 840.dp) 192.dp else 160.dp
        ResultGridBackdrop(previewOpen, Modifier.fillMaxSize()) { gridModifier ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(tileWidth),
                state = state,
                modifier = gridModifier,
                contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.xs, bottom = Spacing.xl),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                content = content,
            )
        }
    }
}
