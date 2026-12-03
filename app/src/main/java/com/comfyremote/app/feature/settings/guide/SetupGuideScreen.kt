package com.comfyremote.app.feature.settings.guide

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.comfyremote.app.R
import com.comfyremote.app.feature.ai.SkillUsageHelpContent
import com.comfyremote.app.feature.generate.ImageViewerDialog
import com.comfyremote.app.ui.Spacing
import com.comfyremote.app.ui.components.BottomActionBar
import com.comfyremote.app.ui.components.CollapsibleCard
import com.comfyremote.app.ui.components.DetailTopBar
import com.comfyremote.app.ui.components.IrisCard
import com.comfyremote.app.ui.components.IrisPrimaryButton
import com.comfyremote.app.ui.components.IrisScaffold
import com.comfyremote.app.ui.components.IrisTonalButton
import com.comfyremote.app.ui.components.SettingRow
import com.comfyremote.app.ui.components.SettingsGroup
import com.comfyremote.app.ui.components.TextAction

@Composable
internal fun SetupGuideScreen(onBack: () -> Unit, onOpen: (SetupGuide) -> Unit) {
    IrisScaffold(topBar = { DetailTopBar(stringResource(R.string.guide_title), onBack = onBack) }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                item {
                    SettingsGroup(title = stringResource(R.string.guide_start_here)) {
                        GuideRow(SetupGuide.AUTODL_WORKFLOWS, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.AUTODL_MODELS, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.LOCAL, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.PROMPT_SKILLS, divider = false, onOpen = onOpen)
                    }
                }
                item {
                    SettingsGroup(title = stringResource(R.string.guide_other_providers)) {
                        GuideRow(SetupGuide.OPENAI, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.GEMINI, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.REPLICATE, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.SILICONFLOW, divider = false, onOpen = onOpen)
                    }
                }
                item {
                    SettingsGroup(title = stringResource(R.string.guide_advanced)) {
                        GuideRow(SetupGuide.CUSTOM, divider = true, onOpen = onOpen)
                        GuideRow(SetupGuide.TEMPLATE, divider = false, onOpen = onOpen)
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideRow(guide: SetupGuide, divider: Boolean, onOpen: (SetupGuide) -> Unit) {
    val icon = when (guide) {
        SetupGuide.AUTODL_WORKFLOWS -> Icons.Outlined.Movie
        SetupGuide.AUTODL_MODELS -> Icons.Outlined.PhotoLibrary
        SetupGuide.LOCAL -> Icons.Outlined.Dns
        SetupGuide.PROMPT_SKILLS -> Icons.Outlined.AutoAwesome
        else -> Icons.Outlined.Cloud
    }
    SettingRow(
        title = stringResource(guide.title),
        detail = stringResource(guide.description),
        icon = icon,
        divider = divider,
        onClick = { onOpen(guide) },
    )
}

@Composable
internal fun SetupGuideChapterScreen(
    guide: SetupGuide,
    onBack: () -> Unit,
    onConfigure: () -> Unit,
    onOpenInstall: (() -> Unit)? = null,
    returningToForm: Boolean = false,
) {
    val links = LocalUriHandler.current
    val resources = LocalContext.current.resources
    val steps = remember(guide) { guide.steps }
    var viewingImage by rememberSaveable(guide) { mutableIntStateOf(0) }
    var skillDetailsOpen by rememberSaveable { mutableStateOf(false) }
    val configureLabel = when {
        returningToForm -> R.string.guide_back_to_config
        guide == SetupGuide.INSTALL -> R.string.guide_next_connect
        guide == SetupGuide.LOCAL -> R.string.guide_open_servers
        guide == SetupGuide.PROMPT_SKILLS -> R.string.ai_help_open_settings
        else -> R.string.guide_open_config
    }
    IrisScaffold(
        topBar = { DetailTopBar(stringResource(guide.title), onBack = onBack) },
        bottomBar = {
            BottomActionBar {
                IrisPrimaryButton(
                    text = stringResource(configureLabel),
                    onClick = onConfigure,
                )
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(guide.description), style = MaterialTheme.typography.bodyMedium)
                        guide.consoleUrl?.let { url ->
                            val label = if (guide == SetupGuide.AUTODL_WORKFLOWS || guide == SetupGuide.AUTODL_MODELS) {
                                R.string.guide_open_token_console
                            } else {
                                R.string.guide_open_key_console
                            }
                            IrisTonalButton(
                                stringResource(label), { links.openUri(url) },
                                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                            )
                        }
                        if (guide == SetupGuide.AUTODL_MODELS) {
                            TextAction(
                                stringResource(R.string.guide_open_model_market),
                                { links.openUri("https://autodl.art/large-model/market") },
                            )
                        }
                        if (guide == SetupGuide.INSTALL) {
                            guide.docsUrl?.let { url ->
                                IrisTonalButton(
                                    stringResource(R.string.guide_open_install_docs), { links.openUri(url) },
                                    icon = Icons.AutoMirrored.Outlined.OpenInNew,
                                )
                            }
                        }
                        onOpenInstall?.let { TextAction(stringResource(R.string.guide_not_installed), it) }
                    }
                }
                itemsIndexed(steps) { index, step ->
                    IrisCard(Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.guide_step_title, index + 1, stringResource(step.title)),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(step.instructions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (step.screenshot != 0) {
                            val zoom = stringResource(R.string.guide_zoom_screenshot)
                            Image(
                                painter = painterResource(step.screenshot),
                                contentDescription = stringResource(step.title),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 300.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.Button, onClickLabel = zoom) { viewingImage = step.screenshot },
                                contentScale = ContentScale.Fit,
                            )
                            Text(
                                stringResource(R.string.guide_screenshot_caption, stringResource(step.source)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (guide == SetupGuide.PROMPT_SKILLS) item {
                    CollapsibleCard(
                        title = stringResource(R.string.ai_help_skill_options),
                        expanded = skillDetailsOpen,
                        onToggle = { skillDetailsOpen = !skillDetailsOpen },
                    ) { SkillUsageHelpContent() }
                }
                if (guide != SetupGuide.INSTALL) guide.docsUrl?.let { url ->
                    item { TextAction(stringResource(R.string.guide_open_docs), { links.openUri(url) }) }
                }
            }
        }
    }
    if (viewingImage != 0) {
        val bitmap = remember(viewingImage) { BitmapFactory.decodeResource(resources, viewingImage) }
        ImageViewerDialog(bitmap, onClose = { viewingImage = 0 })
    }
}

/** Keeps the provider form, including an unsubmitted key, on screen underneath the guide. */
@Composable
internal fun SetupGuideLink(guide: SetupGuide) {
    var open by rememberSaveable(guide) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val label = if (guide.consoleUrl != null) R.string.guide_key_help else R.string.guide_config_help
    TextAction(stringResource(label), onClick = {
        focus.clearFocus()
        open = true
    })
    if (open) {
        val close = { open = false }
        Dialog(
            onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            SetupGuideChapterScreen(guide, onBack = close, onConfigure = close, returningToForm = true)
        }
    }
}
