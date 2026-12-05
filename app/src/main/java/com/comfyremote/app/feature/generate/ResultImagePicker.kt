package com.comfyremote.app.feature.generate

import android.graphics.BitmapFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.R
import com.comfyremote.app.data.media.MediaKind
import com.comfyremote.app.data.media.MediaTypeResolver
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.data.repository.GlassStrength
import com.comfyremote.app.ui.LocalAppSettings
import com.comfyremote.app.ui.components.IrisControlSurface
import com.comfyremote.app.ui.components.rememberDialogControlBackdrop
import java.io.File
import kotlinx.coroutines.launch

internal data class ResultImageChoice(val path: String, val workflow: String, val position: Int, val total: Int)

/** Runs on the I/O dispatcher when the picker opens. Read image headers without allocating bitmaps. */
internal fun selectableResultImages(history: List<HistoryItem>): List<ResultImageChoice> =
    history.sortedByDescending { it.time }.asSequence()
        .flatMap { item ->
            item.images.mapIndexed { index, path ->
                ResultImageChoice(path, item.wfName, index + 1, item.images.size)
            }
        }
        .distinctBy { it.path }
        .filter { choice ->
            if (MediaTypeResolver.kind(choice.path) != MediaKind.IMAGE || !File(choice.path).isFile) return@filter false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(choice.path, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        }
        .toList()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResultImagePicker(
    fieldLabel: String,
    images: List<ResultImageChoice>?,
    libraryError: Boolean,
    gridState: LazyGridState,
    onPick: (String) -> Unit,
    onGallery: () -> Unit,
    onCamera: () -> Unit,
    onMultiPick: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    fun finish(action: () -> Unit) {
        if (closing) return
        closing = true
        action()
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).padding(horizontal = Spacing.lg)) {
            Text(stringResource(R.string.gen_pick_result_for, fieldLabel), style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    libraryError -> Text(stringResource(R.string.history_storage_unreadable))
                    images == null -> CircularProgressIndicator()
                    images.isEmpty() -> Text(stringResource(R.string.gen_no_result_images))
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(88.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = Spacing.md),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(images, key = { it.path }) { image ->
                            Column(
                                modifier = Modifier.clickable(enabled = !closing, role = Role.Button) { finish { onPick(image.path) } },
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f)) {
                                    MediaThumbnail(image.path, maxWidth)
                                }
                                Text(
                                    image.workflow,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (image.total > 1) Text(
                                    stringResource(R.string.gen_result_index, image.position, image.total),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
            val actions: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { moreOpen = true }, enabled = !closing) {
                            Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.gen_image_sources))
                        }
                        DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.gen_camera)) }, onClick = {
                                moreOpen = false
                                finish(onCamera)
                            })
                            if (onMultiPick != null) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.gen_multi_pick)) }, onClick = {
                                    moreOpen = false
                                    finish(onMultiPick)
                                })
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(onClick = { finish(onGallery) }, enabled = !closing) {
                        Text(stringResource(R.string.gen_gallery))
                    }
                }
            }
            Box(Modifier.padding(vertical = Spacing.sm)) {
                if (LocalAppSettings.current.appearance.glass == GlassStrength.OFF) actions()
                else IrisControlSurface(backdrop = rememberDialogControlBackdrop()) { actions() }
            }
        }
    }
}
