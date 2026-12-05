package com.comfyremote.app.feature.generate

import com.comfyremote.app.FieldKind
import com.comfyremote.app.PromptField
import com.comfyremote.app.data.repository.DraftTransfer

private val camelBoundary = Regex("(?<=[a-z0-9])(?=[A-Z])")
private val technicalInput = Regex(
    """(?:^|[^a-z0-9])(?:file|filename|path|directory|url|uri|key|token|id|model|prefix|suffix|format|codec|resolution|ratio)(?:$|[^a-z0-9])"""
)
private val promptHint = Regex(
    """prompt|positive|提示[词詞]|正[向面]|描述|(?:^|[^a-z])(?:text|description|instructions?|caption)(?:$|[^a-z])""",
    RegexOption.IGNORE_CASE,
)

/** Single-line and custom text widgets can hold prompts just as multiline editors can. */
internal fun PromptField.supportsPromptSkills(): Boolean {
    if (kind != FieldKind.TEXT) return false
    val inputName = input.replace(camelBoundary, "_").lowercase()
    return multiline || inputName.endsWith("_prompt") || !technicalInput.containsMatchIn(inputName)
}

internal fun WorkflowDraft.hasUntouchedPrompt(field: PromptField): Boolean =
    field.supportsPromptSkills() && field.key !in values && field.value.isNotBlank()

/** A recorded prompt includes the defaults that were used even when there was no edit. */
internal fun DraftTransfer.withRecordedPrompts(): DraftTransfer {
    if (!carryRecordedPrompts) return this
    val recorded = sourceFields.filter(PromptField::supportsPromptSkills).associate { it.key to it.value }
    return copy(values = recorded + values)
}

internal fun PromptField.looksLikeNegativePrompt(): Boolean {
    val text = "$label $input".lowercase()
    return input.equals("neg", ignoreCase = true) ||
        listOf("negative", "neg_", "neg ", "负面", "负向", "反向", "負面", "負向").any(text::contains)
}

internal fun WorkflowDraft.primaryPositivePrompt(requireText: Boolean = false): PromptField? {
    val candidates = fields.filter { field ->
        field.supportsPromptSkills() && !field.looksLikeNegativePrompt() &&
            (!requireText || (values[field.key] ?: field.value).isNotBlank())
    }
    return candidates.firstOrNull { it.input.equals("prompt", ignoreCase = true) }
        ?: candidates.firstOrNull { promptHint.containsMatchIn("${it.input} ${it.label}") }
        ?: candidates.firstOrNull { it.multiline }
        ?: candidates.firstOrNull()
}
