package com.comfyremote.app.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pending
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.comfyremote.app.HistoryItem
import com.comfyremote.app.R
import com.comfyremote.app.data.media.MediaKind
import com.comfyremote.app.data.media.MediaTypeResolver
import com.comfyremote.app.data.media.decodeSampled
import com.comfyremote.app.data.repository.AccentPalette
import com.comfyremote.app.data.repository.AppearancePreset
import com.comfyremote.app.data.repository.AppearanceSettings
import com.comfyremote.app.data.repository.GlassStrength
import com.comfyremote.app.data.repository.MotionStrength
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.ChoiceRow
import com.comfyremote.app.ui.components.CollapsibleCard
import com.comfyremote.app.ui.components.ControlBackdrop
import com.comfyremote.app.ui.components.IrisControlSurface
import com.comfyremote.app.ui.components.IrisNavigationSurface
import com.comfyremote.app.ui.components.StepperRow
import com.comfyremote.app.ui.components.TextAction
import com.comfyremote.app.ui.components.decorOriginOnScreen
import com.comfyremote.app.ui.components.supportsControlBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val AppearancePreset.label: Int
    get() = when (this) {
        AppearancePreset.CLASSIC -> R.string.appearance_classic
        AppearancePreset.LIQUID -> R.string.appearance_liquid
        AppearancePreset.SIMPLE -> R.string.appearance_simple
    }

@Composable
internal fun AppearanceControls(
    appearance: AppearanceSettings,
    recentResults: List<HistoryItem>,
    onChange: ((AppearanceSettings) -> AppearanceSettings) -> Unit,
) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.appearance_live_preview), style = MaterialTheme.typography.titleSmall)
        AppearancePreview(recentResults, appearance.previewBlurDp)
    }
    ChoiceRow(
        title = stringResource(R.string.appearance_preset),
        options = AppearancePreset.entries.map { it.name to stringResource(it.label) },
        selected = appearance.preset.name,
        onSelect = { value -> onChange { AppearanceSettings.forPreset(AppearancePreset.valueOf(value)) } },
    )
    ChoiceRow(
        title = stringResource(R.string.appearance_accent),
        options = listOf(
            AccentPalette.IRIS.name to stringResource(R.string.app_name),
            AccentPalette.VIOLET.name to stringResource(R.string.appearance_violet),
            AccentPalette.TEAL.name to stringResource(R.string.appearance_teal),
            AccentPalette.ROSE.name to stringResource(R.string.appearance_rose),
        ),
        selected = appearance.accent.name,
        onSelect = { value -> onChange { it.copy(accent = AccentPalette.valueOf(value)) } },
    )
    ChoiceRow(
        title = stringResource(R.string.appearance_glass),
        options = listOf(
            GlassStrength.OFF.name to stringResource(R.string.appearance_off),
            GlassStrength.LIGHT.name to stringResource(R.string.appearance_light),
            GlassStrength.STANDARD.name to stringResource(R.string.appearance_standard),
            GlassStrength.STRONG.name to stringResource(R.string.appearance_strong),
        ),
        selected = appearance.glass.name,
        onSelect = { value -> onChange { it.copy(glass = GlassStrength.valueOf(value)) } },
    )
    ChoiceRow(
        title = stringResource(R.string.appearance_motion),
        detail = stringResource(R.string.appearance_motion_system),
        options = listOf(
            MotionStrength.OFF.name to stringResource(R.string.appearance_off),
            MotionStrength.SOFT.name to stringResource(R.string.appearance_soft),
            MotionStrength.STANDARD.name to stringResource(R.string.appearance_standard),
        ),
        selected = appearance.motion.name,
        onSelect = { value -> onChange { it.copy(motion = MotionStrength.valueOf(value)) } },
        divider = false,
    )
    if (!LocalContext.current.supportsControlBlur && appearance.glass != GlassStrength.OFF) {
        Text(stringResource(R.string.appearance_glass_fallback),
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    CollapsibleCard(
        stringResource(R.string.appearance_advanced),
        expanded = advanced,
        onToggle = { advanced = !advanced },
        modifier = Modifier.padding(horizontal = Spacing.lg),
    ) {
        StepperRow(
            title = stringResource(R.string.appearance_opacity),
            detail = stringResource(R.string.appearance_opacity_readability),
            value = appearance.opacityPercent,
            range = AppearanceSettings.opacityRange,
            onChange = { value -> onChange { it.copy(opacityPercent = value) } },
        )
        StepperRow(
            title = stringResource(R.string.appearance_glass_blur),
            value = appearance.glassBlurDp,
            range = AppearanceSettings.glassBlurRange,
            onChange = { value -> onChange { it.copy(glassBlurDp = value) } },
        )
        StepperRow(
            title = stringResource(R.string.appearance_preview_blur),
            detail = stringResource(R.string.appearance_preview_blur_detail),
            value = appearance.previewBlurDp,
            range = AppearanceSettings.previewBlurRange,
            onChange = { value -> onChange { it.copy(previewBlurDp = value) } },
            divider = false,
        )
    }
    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
        TextAction(stringResource(R.string.appearance_restore_preset), onClick = {
            onChange { AppearanceSettings.forPreset(it.preset) }
        })
        TextAction(stringResource(R.string.appearance_restore_default), onClick = { onChange { AppearanceSettings() } })
    }
}

@Composable
private fun AppearancePreview(recentResults: List<HistoryItem>, previewBlurDp: Int) {
    val bitmap by produceState<ImageBitmap?>(null, recentResults) {
        value = withContext(Dispatchers.IO) {
            recentResults.asSequence().take(12).flatMap { it.images.asSequence() }
                .filter { MediaTypeResolver.kind(it) == MediaKind.IMAGE }
                .firstNotNullOfOrNull { decodeSampled(it, 480) }?.asImageBitmap()
        }
    }
    val art = bitmap ?: ImageBitmap.imageResource(R.mipmap.ic_launcher_art)
    val view = LocalView.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var selected by rememberSaveable { mutableIntStateOf(2) }
    val icons = listOf(Icons.Outlined.AutoAwesome, Icons.Outlined.Pending, Icons.Outlined.PhotoLibrary, Icons.Outlined.Movie)
    val labels = listOf(R.string.nav_create, R.string.nav_tasks, R.string.nav_results, R.string.nav_projects)
    val backdrop = bounds?.let { ControlBackdrop(art, it) }
    Box(
        Modifier.fillMaxWidth().height(172.dp).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .onGloballyPositioned {
                bounds = Rect(it.localToWindow(Offset.Zero) + view.decorOriginOnScreen(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
            },
    ) {
        Image(art, null, Modifier.fillMaxSize().blur(previewBlurDp.dp), contentScale = ContentScale.FillBounds)
        IrisControlSurface(Modifier.align(Alignment.TopEnd).padding(8.dp), backdrop = backdrop) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.SaveAlt, null, Modifier.size(18.dp))
                Icon(Icons.Outlined.MoreHoriz, null, Modifier.size(18.dp))
                Icon(Icons.Outlined.Close, null, Modifier.size(18.dp))
            }
        }
        IrisNavigationSurface(selected, icons.size, Modifier.align(Alignment.BottomCenter),
            indicatorTop = 8.dp, backdrop = backdrop) {
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                icons.forEachIndexed { index, icon ->
                    Box(Modifier.weight(1f).height(48.dp).selectable(
                        selected = selected == index, role = Role.Tab, onClick = { selected = index },
                    ), contentAlignment = Alignment.Center) {
                        val scheme = MaterialTheme.colorScheme
                        Icon(icon, stringResource(labels[index]), tint = if (selected == index) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
