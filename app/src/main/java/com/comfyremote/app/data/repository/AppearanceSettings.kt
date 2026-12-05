package com.comfyremote.app.data.repository

enum class AppearancePreset { CLASSIC, LIQUID, SIMPLE }
enum class AccentPalette { IRIS, VIOLET, TEAL, ROSE }
enum class GlassStrength { OFF, LIGHT, STANDARD, STRONG }
enum class MotionStrength { OFF, SOFT, STANDARD }

data class AppearanceSettings(
    val preset: AppearancePreset = AppearancePreset.CLASSIC,
    val accent: AccentPalette = AccentPalette.IRIS,
    val glass: GlassStrength = GlassStrength.OFF,
    val motion: MotionStrength = MotionStrength.SOFT,
    val opacityPercent: Int = 92,
    val glassBlurDp: Int = 10,
    val previewBlurDp: Int = 4,
) {
    companion object {
        val opacityRange = 88..100
        val glassBlurRange = 0..18
        val previewBlurRange = 0..8

        fun forPreset(preset: AppearancePreset): AppearanceSettings = when (preset) {
            AppearancePreset.CLASSIC -> AppearanceSettings()
            AppearancePreset.LIQUID -> AppearanceSettings(
                preset = preset,
                glass = GlassStrength.STANDARD,
                motion = MotionStrength.STANDARD,
            )
            AppearancePreset.SIMPLE -> AppearanceSettings(
                preset = preset,
                motion = MotionStrength.OFF,
                previewBlurDp = 0,
            )
        }
    }
}
