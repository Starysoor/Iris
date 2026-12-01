package com.comfyremote.app.feature.generate

import android.graphics.BitmapFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.R
import com.comfyremote.app.data.media.MediaKind
import com.comfyremote.app.data.media.MediaTypeResolver
import java.io.File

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

@Composable
internal fun ResultImagePicker(
    fieldLabel: String,
    images: List<ResultImageChoice>?,
    libraryError: Boolean,
    onPick: (String) -> Unit,
    onGallery: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gen_pick_result_for, fieldLabel)) },
        text = {
            when {
                libraryError -> Text(stringResource(R.string.history_storage_unreadable))
                images == null -> CircularProgressIndicator()
                images.isEmpty() -> Text(stringResource(R.string.gen_no_result_images))
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(88.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(images, key = { it.path }) { image ->
                        Column(
                            modifier = Modifier.clickable(role = Role.Button) { onPick(image.path) },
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
        },
        confirmButton = { TextButton(onClick = onGallery) { Text(stringResource(R.string.gen_gallery)) } },
        dismissButton = { DismissAction(stringResource(R.string.action_cancel), onDismiss) },
    )
}
