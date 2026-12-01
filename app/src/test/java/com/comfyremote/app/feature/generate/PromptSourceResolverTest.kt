package com.comfyremote.app.feature.generate

import com.comfyremote.app.FieldKind
import com.comfyremote.app.PromptField
import com.comfyremote.app.WorkflowConverter
import com.comfyremote.app.data.cloud.CloudPromptBuilder
import com.comfyremote.app.data.cloud.CloudWorkflowMapping
import com.comfyremote.app.data.cloud.CloudWorkflowParser
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptSourceResolverTest {
    private val positive = PromptField(
        key = "1:text",
        nodeId = "1",
        input = "text",
        label = "Positive Prompt · text",
        kind = FieldKind.TEXT,
        value = "default positive",
        multiline = true,
    )
    private val negative = PromptField(
        key = "2:text",
        nodeId = "2",
        input = "text",
        label = "Negative Prompt · text",
        kind = FieldKind.TEXT,
        value = "default negative",
        multiline = true,
    )

    @Test
    fun negativeSkillOnPositiveFieldUsesCurrentPositiveText() {
        val draft = WorkflowDraft("wf.json", "wf", listOf(positive, negative))
        assertEquals("fresh positive", resolveNegativePromptSource(draft, positive.key, "fresh positive"))
    }

    @Test
    fun negativeSkillOnNegativeFieldReadsPositiveField() {
        val draft = WorkflowDraft(
            "wf.json",
            "wf",
            listOf(positive, negative),
            values = mapOf(positive.key to "edited positive", negative.key to "edited negative"),
        )
        assertEquals("edited positive", resolveNegativePromptSource(draft, negative.key, "edited negative"))
    }

    @Test
    fun negativeSkillOnNegativeFieldRequiresNonBlankPositiveText() {
        val blankPositive = positive.copy(value = "")
        val draft = WorkflowDraft("wf.json", "wf", listOf(blankPositive, negative))
        assertNull(resolveNegativePromptSource(draft, negative.key, "existing negative"))
    }

    @Test
    fun autoDlSingleLineVideoPromptsSupportSkillsAndKeepTheirOriginalRequestKeys() = runBlocking {
        val spec = CloudWorkflowParser.detail(JSONObject("""{"data":{
            "uuid":"motion","name":"镜头","output_type":"video","input_rules":{
                "output_path":{"type":"string","default":"out/"},
                "scene":{"type":"string","display_name":"动作描述","required":true},
                "negative_prompt":{"type":"text"},
                "notes":{"type":"textarea"}
            }
        }}"""))
        val fields = CloudWorkflowMapping.fields(spec)
        val scene = fields.single { it.key == "scene" }
        assertFalse(scene.multiline)
        assertTrue(scene.supportsPromptSkills())
        assertTrue(fields.single { it.key == "negative_prompt" }.supportsPromptSkills())
        assertFalse(fields.single { it.key == "output_path" }.supportsPromptSkills())
        assertTrue(fields.single { it.key == "notes" }.multiline)
        val draft = WorkflowDraft("autodl:motion", spec.name, fields, mapOf("scene" to "缓慢拉远"), cloud = spec)
        assertEquals(scene, draft.primaryPositivePrompt())
        assertEquals("缓慢拉远", resolveNegativePromptSource(draft, "negative_prompt", ""))
        val (body, _) = CloudPromptBuilder.build(spec, fields, draft.values, false) { null }
        assertEquals("缓慢拉远", body.getString("scene"))
    }

    @Test
    fun primitiveVideoTextRemainsEditableAcrossCanvasAndApiFormatsWithoutReplacingLinks() {
        val schema = JSONObject("""{
            "Shot":{"input":{"required":{"motion":["STRING",{"forceInput":true}]}}},
            "SaveVideo":{"input":{"required":{"video":["VIDEO"]}},"output_node":true}
        }""")
        val canvas = """{"nodes":[
            {"id":1,"type":"PrimitiveNode","widgets_values":["pan left"]},
            {"id":2,"type":"Shot","inputs":[{"name":"motion","link":4}]},
            {"id":3,"type":"SaveVideo","inputs":[{"name":"video","link":5}]}
        ],"links":[[4,1,0,2,0,"STRING"],[5,2,0,3,0,"VIDEO"]]}"""
        val fromCanvas = WorkflowConverter.convert(canvas, schema)
        val fromApi = WorkflowConverter.convert(fromCanvas.prompt.toString(), schema)
        for (converted in listOf(fromCanvas, fromApi)) {
            val field = converted.fields.single()
            assertEquals("pan left", field.value)
            assertTrue(field.supportsPromptSkills())
            val draft = WorkflowDraft("shot.json", "镜头", converted.fields, outputKinds = converted.outputKinds)
            assertEquals(field, draft.primaryPositivePrompt())
            assertEquals(VisionMode.VIDEO, VisionContext.mode(draft))
            val (prompt, _) = WorkflowConverter.buildPrompt(converted, mapOf(field.key to "pan right"), false)
            assertEquals("pan right", prompt.getJSONObject("2").getJSONObject("inputs").getString("motion"))
            assertEquals("2", prompt.getJSONObject("3").getJSONObject("inputs").getJSONArray("video").getString(0))
        }
    }

    @Test
    fun technicalAndNegativeOnlyFieldsAreNeverAutomaticRewriteTargets() {
        val path = positive.copy(input = "filenamePrefix", label = "SaveVideo", multiline = false)
        val draft = WorkflowDraft("wf", "Shot", listOf(path, negative))
        assertFalse(path.supportsPromptSkills())
        assertNull(draft.primaryPositivePrompt())
        assertNull(resolveNegativePromptSource(draft, negative.key, "blurry"))
    }
}
