package com.cutcraft.studio.model

import android.graphics.ColorMatrix

enum class VideoFormat(val label: String, val ratioLabel: String, val width: Int, val height: Int, val wpm: Int) {
    REEL("Reel / Short", "9:16", 720, 1280, 155),
    YOUTUBE("YouTube", "16:9", 1280, 720, 146),
    DOC("Documentary", "16:9", 1280, 720, 134),
}

enum class MotionStyle(val label: String) {
    ZOOM_IN("Zoom In"),
    ZOOM_OUT("Zoom Out"),
    PAN_RIGHT("Pan Right"),
    HOLD("Slow Hold"),
}

enum class MusicMood(val label: String, val keywords: List<String>) {
    DOCUMENTARY("Documentary Tension", listOf("suspense", "mysterious", "dark", "tension", "somber", "dramatic")),
    EMOTIONAL("Emotional Piano", listOf("calming", "sad", "piano", "reflective", "peaceful", "relaxed")),
    MYSTERY("Dark Mystery", listOf("eerie", "mysterious", "dark", "suspense", "unsettled", "ambient")),
    EPIC("Epic Cinematic", listOf("epic", "action", "driving", "intense", "heroic", "dramatic")),
    MODERN("Clean Modern / Chill", listOf("bright", "grooving", "uplifting", "light", "bouncy", "chill")),
}

enum class ColorGrade(
    val label: String,
    val contrast: Float,
    val saturation: Float,
    val brightness: Float,
    val redShift: Float,
    val blueShift: Float,
    val vignetteAlpha: Int,
) {
    WARM_DOC("Warm Doc", 1.12f, 1.08f, -6f, 12f, -10f, 95),
    DARK_THRILLER("Dark Thriller", 1.22f, 0.78f, -14f, -8f, 14f, 120),
    CLEAN_MODERN("Clean Modern", 1.06f, 1.05f, 4f, 0f, 2f, 35),
    GOLDEN_FILM("Golden Film", 1.08f, 1.18f, 2f, 18f, -14f, 80),
    VIRAL_PUNCH("Vibrant Reel", 1.20f, 1.28f, 5f, 6f, -2f, 55);

    fun toColorMatrix(): ColorMatrix {
        val sat = ColorMatrix().apply { setSaturation(saturation) }
        val t = (-0.5f * contrast + 0.5f) * 255f + brightness
        val cb = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, t + redShift,
                0f, contrast, 0f, 0f, t,
                0f, 0f, contrast, 0f, t + blueShift,
                0f, 0f, 0f, 1f, 0f
            )
        )
        sat.postConcat(cb)
        return sat
    }
}

data class MediaCandidate(
    val title: String,
    val source: String,
    val imageUrl: String,
)

data class MusicTrack(
    val id: String,
    val title: String,
    val filename: String,
    val length: String,
    val bpm: String,
    val feel: String,
    val streamUrl: String,
    val credit: String,
)

data class SceneItem(
    val id: String,
    val index: Int,
    val text: String,
    val durationSec: Float,
    val paceTag: String, // HOOK / FLOW / HOLD
    val motion: MotionStyle,
    val imageUrl: String,
    val imageTitle: String,
    val imageSource: String,
    val searchQuery: String,
    val recordedAudioPath: String? = null,
    val aiPrompt: String = "",
    val aiModelHint: String = "",
)

data class CutCraftProject(
    val topic: String,
    val format: VideoFormat,
    val mood: MusicMood,
    val grade: ColorGrade,
    val scenes: List<SceneItem>,
    val music: MusicTrack?,
    val musicOptions: List<MusicTrack>,
    val musicVolume: Float = 0.22f,
)
