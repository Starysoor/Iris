package com.comfyremote.app.feature.settings.guide

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.comfyremote.app.R
import com.comfyremote.app.data.cloud.AutoDlConfig
import com.comfyremote.app.data.cloud.AutoDlModelRepository
import com.comfyremote.app.data.cloud.CustomOpenAiRepository
import com.comfyremote.app.data.cloud.CustomTemplateRepository
import com.comfyremote.app.data.cloud.GeminiImageRepository
import com.comfyremote.app.data.cloud.OpenAiCompatibleImageRepository
import com.comfyremote.app.data.cloud.ReplicateRepository
import com.comfyremote.app.data.cloud.SiliconFlowRepository

private const val AUTODL_TOKENS = "https://autodl.art/large-model/tokens"
private const val COMFY_INSTALL = "https://docs.comfy.org/installation/desktop/overview"

internal data class GuideStep(
    @StringRes val title: Int,
    @StringRes val instructions: Int,
    @DrawableRes val screenshot: Int = 0,
    @StringRes val source: Int = R.string.guide_screenshot_web,
)

internal enum class SetupGuide(
    val id: String,
    @StringRes val title: Int,
    @StringRes val description: Int,
    val providerId: String? = null,
    val consoleUrl: String? = null,
    val docsUrl: String? = null,
) {
    AUTODL_WORKFLOWS(
        "autodl-workflows", R.string.guide_autodl_workflows, R.string.guide_autodl_workflows_desc,
        AutoDlConfig.PROVIDER, AUTODL_TOKENS, "https://autodl.art/docs/comfyui_api/",
    ),
    AUTODL_MODELS(
        "autodl-models", R.string.guide_autodl_models, R.string.guide_autodl_models_desc,
        AutoDlModelRepository.PROVIDER, AUTODL_TOKENS, "https://autodl.art/docs/Z-Image-Turbo/",
    ),
    LOCAL(
        "comfyui", R.string.guide_local, R.string.guide_local_desc,
        docsUrl = "https://docs.comfy.org/installation/desktop/usage/build-startup-arguments",
    ),
    INSTALL("install-comfyui", R.string.guide_install, R.string.guide_install_desc, docsUrl = COMFY_INSTALL),
    PROMPT_SKILLS("prompt-skills", R.string.ai_help_title, R.string.ai_help_intro),
    OPENAI(
        "openai", R.string.guide_openai, R.string.guide_openai_desc,
        OpenAiCompatibleImageRepository.PROVIDER, "https://platform.openai.com/api-keys",
        "https://developers.openai.com/api/docs/quickstart#create-and-export-an-api-key",
    ),
    GEMINI(
        "gemini", R.string.guide_gemini, R.string.guide_gemini_desc,
        GeminiImageRepository.PROVIDER, "https://aistudio.google.com/apikey",
        "https://aistudio.google.com/docs/api-key",
    ),
    REPLICATE(
        "replicate", R.string.guide_replicate, R.string.guide_replicate_desc,
        ReplicateRepository.PROVIDER, "https://replicate.com/account/api-tokens",
        "https://replicate.com/docs/topics/security/api-tokens",
    ),
    SILICONFLOW(
        "siliconflow", R.string.guide_siliconflow, R.string.guide_siliconflow_desc,
        SiliconFlowRepository.PROVIDER, "https://cloud.siliconflow.cn/me/account/ak",
        "https://docs.siliconflow.cn/docs/usercases/use-siliconcloud-in-wendao",
    ),
    CUSTOM(
        "custom-api", R.string.guide_custom, R.string.guide_custom_desc, CustomOpenAiRepository.PROVIDER,
    ),
    TEMPLATE(
        "json-template", R.string.guide_template, R.string.guide_template_desc, CustomTemplateRepository.PROVIDER,
    );

    val steps: List<GuideStep>
        get() = when (this) {
            AUTODL_WORKFLOWS -> autoDlSteps(
                group = GuideStep(
                    R.string.guide_comfyui_group, R.string.guide_comfyui_group_text,
                    R.drawable.guide_autodl_workflow_group, R.string.guide_screenshot_docs,
                ),
                configure = GuideStep(
                    R.string.guide_config_workflow, R.string.guide_config_workflow_text,
                    R.drawable.guide_iris_autodl_workflows, R.string.guide_screenshot_iris,
                ),
                finish = GuideStep(R.string.guide_open_workflow, R.string.guide_open_workflow_text),
            )
            AUTODL_MODELS -> autoDlSteps(
                group = GuideStep(
                    R.string.guide_model_group, R.string.guide_model_group_text,
                    R.drawable.guide_autodl_model_groups, R.string.guide_screenshot_docs,
                ),
                configure = GuideStep(
                    R.string.guide_config_model, R.string.guide_config_autodl_model_text,
                    R.drawable.guide_iris_autodl_models, R.string.guide_screenshot_iris,
                ),
                finish = openModel,
            )
            LOCAL -> listOf(
                GuideStep(
                    R.string.guide_local_start, R.string.guide_local_start_text,
                    R.drawable.guide_comfy_startup, R.string.guide_screenshot_docs,
                ),
                GuideStep(R.string.guide_local_find_address, R.string.guide_local_find_address_text),
                GuideStep(R.string.guide_local_browser, R.string.guide_local_browser_text),
                GuideStep(
                    R.string.guide_local_config, R.string.guide_local_config_text,
                    R.drawable.guide_iris_server, R.string.guide_screenshot_iris,
                ),
            )
            INSTALL -> listOf(
                GuideStep(
                    R.string.guide_install_download, R.string.guide_install_download_text,
                    R.drawable.guide_comfy_download, R.string.guide_screenshot_docs,
                ),
                GuideStep(
                    R.string.guide_install_comfy, R.string.guide_install_comfy_text,
                    R.drawable.guide_comfy_install, R.string.guide_screenshot_docs,
                ),
                GuideStep(
                    R.string.guide_install_launch, R.string.guide_install_launch_text,
                    R.drawable.guide_comfy_local, R.string.guide_screenshot_docs,
                ),
            )
            PROMPT_SKILLS -> listOf(
                GuideStep(R.string.ai_help_configure, R.string.ai_help_configure_body),
                GuideStep(R.string.ai_help_try_prompt, R.string.ai_help_try_prompt_body),
                GuideStep(R.string.ai_help_choose_skill, R.string.ai_help_choose_skill_body),
                GuideStep(R.string.ai_help_review_result, R.string.ai_help_review_result_body),
            )
            OPENAI -> modelSteps(
                login = GuideStep(R.string.guide_sign_in, R.string.guide_openai_login, R.drawable.guide_openai_login),
                create = GuideStep(
                    R.string.guide_create_key, R.string.guide_openai_key,
                    R.drawable.guide_openai_key_docs, R.string.guide_screenshot_docs,
                ),
            )
            GEMINI -> modelSteps(
                login = GuideStep(R.string.guide_sign_in, R.string.guide_gemini_login, R.drawable.guide_gemini_login),
                create = GuideStep(
                    R.string.guide_create_key, R.string.guide_gemini_key,
                    R.drawable.guide_gemini_key_docs, R.string.guide_screenshot_docs,
                ),
            )
            REPLICATE -> modelSteps(
                login = GuideStep(R.string.guide_sign_in, R.string.guide_replicate_login, R.drawable.guide_replicate_login),
                create = GuideStep(
                    R.string.guide_create_token, R.string.guide_replicate_key,
                    R.drawable.guide_replicate_key_docs, R.string.guide_screenshot_docs,
                ),
                model = GuideStep(R.string.guide_config_model, R.string.guide_config_replicate_text),
            )
            SILICONFLOW -> modelSteps(
                login = GuideStep(R.string.guide_sign_in, R.string.guide_silicon_login, R.drawable.guide_silicon_login),
                create = GuideStep(
                    R.string.guide_create_key, R.string.guide_silicon_key,
                    R.drawable.guide_silicon_key_console, R.string.guide_screenshot_docs,
                ),
            )
            CUSTOM -> listOf(
                GuideStep(R.string.guide_ask_provider, R.string.guide_ask_provider_text),
                GuideStep(R.string.guide_config_model, R.string.guide_custom_config_text),
                openModel,
            )
            TEMPLATE -> listOf(
                GuideStep(R.string.guide_ask_provider, R.string.guide_template_details),
                GuideStep(R.string.guide_config_model, R.string.guide_template_config_text),
                GuideStep(R.string.guide_test_template, R.string.guide_test_template_text),
            )
        }

    companion object {
        fun forProvider(providerId: String): SetupGuide? = entries.firstOrNull { it.providerId == providerId }
        fun fromId(id: String?): SetupGuide? = entries.firstOrNull { it.id == id }
    }
}

private fun autoDlSteps(group: GuideStep, configure: GuideStep, finish: GuideStep) = listOf(
    GuideStep(R.string.guide_sign_in, R.string.guide_autodl_login, R.drawable.guide_autodl_login),
    GuideStep(R.string.guide_create_token, R.string.guide_autodl_create, R.drawable.guide_autodl_tokens),
    group,
    GuideStep(R.string.guide_copy_key, R.string.guide_autodl_copy, R.drawable.guide_autodl_key_column),
    configure,
    finish,
)

private val openModel = GuideStep(R.string.guide_open_model, R.string.guide_open_model_text)

private fun modelSteps(
    login: GuideStep,
    create: GuideStep,
    model: GuideStep = GuideStep(R.string.guide_config_model, R.string.guide_config_model_text),
) = listOf(login, create, model, openModel)
