package com.comfyremote.app.feature.project

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import com.comfyremote.app.data.project.ProjectCatalogFilter
import com.comfyremote.app.ui.components.IrisChip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.comfyremote.app.R
import com.comfyremote.app.data.project.VideoProject
import com.comfyremote.app.feature.generate.MediaThumbnail
import com.comfyremote.app.ui.IrisType
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.ChipTone
import com.comfyremote.app.ui.components.EmptyState
import com.comfyremote.app.ui.components.InfoBanner
import com.comfyremote.app.ui.components.BannerTone
import com.comfyremote.app.ui.components.IrisScaffold
import com.comfyremote.app.ui.components.IrisTonalButton
import com.comfyremote.app.ui.components.LargeTopBar
import com.comfyremote.app.ui.components.ListRow
import com.comfyremote.app.ui.components.StatusChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ProjectThumbSize = 56.dp

@Composable
fun ProjectListScreen(
    viewModel: ProjectViewModel,
    onOpenProject: (String, String?) -> Unit,
) {
    val projects by viewModel.projects.collectAsState()
    val loadError by viewModel.projectLoadError.collectAsState()
    val workflows by viewModel.workflows.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var creating by remember { mutableStateOf(false) }
    var restoringBackup by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importProjectPackage)
    }
    var filterMode by rememberSaveable { mutableStateOf(ProjectCatalogFilter.Mode.CURRENT) }
    val filteredProjects = remember(projects, filterMode) {
        ProjectCatalogFilter.filter(projects, filterMode).sortedByDescending { it.updatedAt }
    }
    val mostRecentId = projects.filterNot { it.archived }.maxByOrNull { it.updatedAt }?.id

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.clearMessage() }
    }

    IrisScaffold(
        snackbarHostState = snackbar,
        topBar = {
            LargeTopBar(
                title = stringResource(R.string.proj_title),
                subtitle = stringResource(R.string.proj_subtitle, projects.size),
                actions = {
                    TextButton(
                        onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                        enabled = loadError == null,
                    ) { Text(stringResource(R.string.proj_package_import)) }
                    IconButton(onClick = { creating = true }, enabled = loadError == null) {
                        Icon(Icons.Outlined.Add, stringResource(R.string.proj_new))
                    }
                },
            )
        },
    ) { pad ->
        if (projects.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loadError != null) {
                    Column(Modifier.padding(Spacing.gutter), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        InfoBanner(text = stringResource(R.string.proj_storage_unreadable), tone = BannerTone.Error)
                        Text(stringResource(R.string.proj_storage_recovery),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IrisTonalButton(
                            text = stringResource(R.string.proj_backup_restore),
                            onClick = { restoringBackup = true },
                        )
                    }
                } else EmptyState(
                    title = stringResource(R.string.proj_empty_title),
                    detail = stringResource(R.string.proj_empty_detail),
                    icon = Icons.Outlined.Movie,
                    action = {
                        IrisTonalButton(
                            text = stringResource(R.string.proj_new),
                            onClick = { creating = true },
                            icon = Icons.Outlined.Add,
                        )
                    },
                )
            }
        } else {
            Column(Modifier.padding(pad).fillMaxSize()) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    items(ProjectCatalogFilter.Mode.entries) { mode ->
                        IrisChip(
                            label = stringResource(when (mode) {
                                ProjectCatalogFilter.Mode.CURRENT -> R.string.proj_mgmt_current
                                ProjectCatalogFilter.Mode.COMPLETED -> R.string.proj_mgmt_completed
                                ProjectCatalogFilter.Mode.ARCHIVED -> R.string.proj_mgmt_archived
                                ProjectCatalogFilter.Mode.ALL -> R.string.proj_mgmt_all
                            }),
                            selected = filterMode == mode,
                            onClick = { filterMode = mode },
                            count = ProjectCatalogFilter.filter(projects, mode).size,
                        )
                    }
                }
                if (filteredProjects.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.proj_mgmt_empty_filter),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.sm, bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                items(filteredProjects, key = { it.id }) { project ->
                    ProjectRow(
                        project = project,
                        workflowName = workflows.firstOrNull {
                            it.path == project.workflowPath || it.workflowId == project.workflowId
                        }?.let { "${it.providerLabel} · ${it.name}" }
                            ?: project.workflowPath.ifBlank { project.workflowId },
                        recent = project.id == mostRecentId,
                        onClick = { onOpenProject(project.id, null) },
                        onContinue = { shotId -> onOpenProject(project.id, shotId) },
                    )
                }
            }
                }
            }
        }
    }


    if (restoringBackup) {
        ProjectBackupRestoreDialog(
            backups = viewModel.availableProjectBackups(),
            onDismiss = { restoringBackup = false },
            onRestore = { filename ->
                if (viewModel.restoreProjectBackup(filename)) restoringBackup = false
            },
        )
    }

    if (creating && loadError == null) {
        CreateProjectDialog(
            workflows = workflows,
            onDismiss = { creating = false },
            onCreate = { title, workflowPath, style, synopsis, chainFrames ->
                val project = viewModel.createProject(title, workflowPath, style, synopsis, chainFrames)
                creating = false
                project?.let { onOpenProject(it.id, null) }
            },
        )
    }
}

@Composable
private fun ProjectRow(
    project: VideoProject,
    workflowName: String,
    recent: Boolean,
    onClick: () -> Unit,
    onContinue: (String) -> Unit,
) {
    val nextShot = if (project.archived) null else project.shots.withIndex()
        .filter { it.value.status != "done" }
        .maxByOrNull { it.value.updatedAt }
    val done = project.shots.count { it.status == "done" }
    val total = project.shots.size
    val tone = when {
        project.shots.any { it.status == "running" } -> ChipTone.Accent
        project.shots.any { it.status == "failed" } -> ChipTone.Error
        total > 0 && done == total -> ChipTone.Success
        else -> ChipTone.Neutral
    }
    val cover = project.shots.lastOrNull { it.resultPath != null }?.resultPath
        ?: project.shots.lastOrNull { it.lastFramePath != null }?.lastFramePath
        ?: project.assets.firstOrNull { it.kind == com.comfyremote.app.data.reference.AssetKind.IMAGE }?.path
    ListRow(
        title = project.title,
        subtitle = workflowName.ifBlank { stringResource(R.string.proj_no_default_workflow) },
        onClick = onClick,
        accent = recent,
        leading = { ProjectCover(cover) },
        footer = if (nextShot != null) {
            {
                TextButton(onClick = { onContinue(nextShot.value.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.project_continue_shot, nextShot.index + 1))
                }
            }
        } else null,
        meta = {
            StatusChip("$done/$total", tone = tone)
            Text(
                if (recent) stringResource(R.string.project_most_recent) else
                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(project.updatedAt)),
                style = IrisType.meta,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun ProjectCover(path: String?) {
    if (path != null) {
        MediaThumbnail(path, ProjectThumbSize, Modifier.clip(MaterialTheme.shapes.medium))
    } else {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(ProjectThumbSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
