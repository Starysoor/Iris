package com.comfyremote.app.data.repository

import com.comfyremote.app.PromptField
import com.comfyremote.app.data.reference.ReferenceRole

/** One-shot handoff used when History/Task Center reopens a workflow for editing. */
data class DraftTransfer(
    val workflowPath: String,
    val workflowName: String,
    val values: Map<String, String>,
    val randomSeed: Boolean,
    /** Source field metadata for semantic cross-workflow remapping; empty for legacy records. */
    val sourceFields: List<PromptField> = emptyList(),
    /** Original server for cross-server reuse/continuation. Blank legacy records keep the current server. */
    val serverUrl: String? = null,
    /** Local generated image to upload into the first compatible image input on reopen. */
    val referenceLocalPath: String? = null,
    /** Set when this draft was opened from a storyboard shot. */
    val storyboardProjectId: String? = null,
    val storyboardShotId: String? = null,
    /** True when the user chose "pick a workflow" instead of returning to the original one. */
    val reuseAcrossWorkflows: Boolean = false,
    /** Multiple local reference images for consecutive image inputs. */
    val referenceLocalPaths: List<String> = emptyList(),
    /** Verified workflow field keys for explicit local media bindings. */
    val referenceFieldPaths: Map<String, String> = emptyMap(),
    val studioPrompt: String? = null,
    val studioStageKind: String? = null,
    val restoreStudioPrompt: Boolean = false,
    val referenceRolePaths: Map<ReferenceRole, String> = emptyMap(),
    /** Interactive result reuse asks for a target only when the loaded workflow has several image inputs. */
    val chooseReferenceField: Boolean = false,
    /** Result reuse carries the values that ran. An editing switch carries only user edits. */
    val carryRecordedPrompts: Boolean = true,
)

class DraftTransferRepository {
    private val lock = Any()
    private var pending: DraftTransfer? = null

    fun put(transfer: DraftTransfer) = synchronized(lock) { pending = transfer }

    fun peek(): DraftTransfer? = synchronized(lock) { pending }

    fun consume(workflowPath: String): DraftTransfer? = synchronized(lock) {
        pending?.takeIf {
            it.workflowPath == workflowPath || it.reuseAcrossWorkflows
        }?.also { pending = null }
    }

    fun clear() = synchronized(lock) { pending = null }
}
