package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class PreviewResolution(val width: Int, val height: Int, val label: String) {
    P720(1280, 720, "720p"),
    P540(960, 540, "540p")
}

enum class VideoResolution(val width: Int, val height: Int, val label: String) {
    P1080(1920, 1080, "1080p"),
    P720(1280, 720, "720p")
}

enum class VideoFps(val fps: Int, val label: String) {
    FPS_24(24, "24 fps"),
    FPS_30(30, "30 fps"),
    FPS_60(60, "60 fps")
}

enum class SelfTimerOption(val seconds: Int, val label: String) {
    OFF(0, "Off"),
    S3(3, "3s"),
    S10(10, "10s")
}

enum class CompositionGuide(val label: String) {
    OFF("Off"),
    GRID_3X3("3×3 Grid"),
    XPAN_65_24("65:24 XPan")
}

enum class WhiteBalancePreset(val kelvin: Int, val shortLabel: String) {
    AUTO(0, "AUTO"),
    K3200(3200, "3200K"),
    K5500(5500, "5500K"),
    K6500(6500, "6500K"),
    K7500(7500, "7500K")
}

enum class MotionBlurMode(val strength: Float, val label: String) {
    OFF(0f, "Off"),
    NATURAL(0.42f, "180°"),
    STRONG(0.62f, "Strong")
}

data class CameraSettings(
    val videoResolution: VideoResolution = VideoResolution.P1080,
    val videoFps: VideoFps = VideoFps.FPS_30,
    val videoBitrateMbps: Int = 20,
    val motionBlurMode: MotionBlurMode = MotionBlurMode.NATURAL,
    val previewResolution: PreviewResolution = PreviewResolution.P720,
    val compositionGuide: CompositionGuide = CompositionGuide.OFF,
    val mirrorFrontCamera: Boolean = true,
    val selfTimer: SelfTimerOption = SelfTimerOption.OFF,
    val audioEnabled: Boolean = true,
    val eisEnabled: Boolean = true,
    val activeLutId: String? = null,
    val lutIntensity: Float = 1.0f
)

private val Context.settingsDataStore by preferencesDataStore(name = "cubecam_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val VIDEO_RES = stringPreferencesKey("video_res")
        val VIDEO_FPS = intPreferencesKey("video_fps")
        val BITRATE_MBPS = intPreferencesKey("bitrate_mbps")
        val MOTION_BLUR = stringPreferencesKey("motion_blur")
        val PREVIEW_RES = stringPreferencesKey("preview_res")
        val COMP_GUIDE = stringPreferencesKey("comp_guide")
        val MIRROR_FRONT = booleanPreferencesKey("mirror_front")
        val SELF_TIMER = intPreferencesKey("self_timer")
        val AUDIO_ENABLED = booleanPreferencesKey("audio_enabled")
        val EIS_ENABLED = booleanPreferencesKey("eis_enabled")
        val ACTIVE_LUT_ID = stringPreferencesKey("active_lut_id")
        val LUT_INTENSITY = floatPreferencesKey("lut_intensity")
    }

    val settingsFlow: Flow<CameraSettings> = context.settingsDataStore.data.map { prefs ->
        val vResName = prefs[Keys.VIDEO_RES] ?: VideoResolution.P1080.name
        val fpsVal = prefs[Keys.VIDEO_FPS] ?: VideoFps.FPS_30.fps
        val blurName = prefs[Keys.MOTION_BLUR] ?: MotionBlurMode.NATURAL.name
        val resName = prefs[Keys.PREVIEW_RES] ?: PreviewResolution.P720.name
        val guideName = prefs[Keys.COMP_GUIDE] ?: CompositionGuide.OFF.name
        val timerVal = prefs[Keys.SELF_TIMER] ?: 0
        CameraSettings(
            videoResolution = runCatching { VideoResolution.valueOf(vResName) }
                .getOrDefault(VideoResolution.P1080),
            videoFps = VideoFps.entries.firstOrNull { it.fps == fpsVal } ?: VideoFps.FPS_30,
            videoBitrateMbps = prefs[Keys.BITRATE_MBPS] ?: 20,
            motionBlurMode = runCatching { MotionBlurMode.valueOf(blurName) }
                .getOrDefault(MotionBlurMode.NATURAL),
            previewResolution = runCatching { PreviewResolution.valueOf(resName) }
                .getOrDefault(PreviewResolution.P720),
            compositionGuide = runCatching { CompositionGuide.valueOf(guideName) }
                .getOrDefault(CompositionGuide.OFF),
            mirrorFrontCamera = prefs[Keys.MIRROR_FRONT] ?: true,
            selfTimer = SelfTimerOption.entries.firstOrNull { it.seconds == timerVal } ?: SelfTimerOption.OFF,
            audioEnabled = prefs[Keys.AUDIO_ENABLED] ?: true,
            eisEnabled = prefs[Keys.EIS_ENABLED] ?: true,
            activeLutId = prefs[Keys.ACTIVE_LUT_ID]?.takeIf { it.isNotEmpty() },
            lutIntensity = (prefs[Keys.LUT_INTENSITY] ?: 1.0f).coerceIn(0f, 1f)
        )
    }

    suspend fun setVideoResolution(res: VideoResolution) {
        context.settingsDataStore.edit { it[Keys.VIDEO_RES] = res.name }
    }

    suspend fun setVideoFps(fps: VideoFps) {
        context.settingsDataStore.edit { it[Keys.VIDEO_FPS] = fps.fps }
    }

    suspend fun setBitrateMbps(mbps: Int) {
        context.settingsDataStore.edit { it[Keys.BITRATE_MBPS] = mbps }
    }

    suspend fun setMotionBlurMode(mode: MotionBlurMode) {
        context.settingsDataStore.edit { it[Keys.MOTION_BLUR] = mode.name }
    }

    suspend fun setPreviewResolution(res: PreviewResolution) {
        context.settingsDataStore.edit { it[Keys.PREVIEW_RES] = res.name }
    }

    suspend fun setCompositionGuide(guide: CompositionGuide) {
        context.settingsDataStore.edit { it[Keys.COMP_GUIDE] = guide.name }
    }

    suspend fun setMirrorFrontCamera(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.MIRROR_FRONT] = enabled }
    }

    suspend fun setSelfTimer(timer: SelfTimerOption) {
        context.settingsDataStore.edit { it[Keys.SELF_TIMER] = timer.seconds }
    }

    suspend fun setAudioEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUDIO_ENABLED] = enabled }
    }

    suspend fun setEisEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.EIS_ENABLED] = enabled }
    }

    suspend fun setActiveLutId(id: String?) {
        context.settingsDataStore.edit { it[Keys.ACTIVE_LUT_ID] = id ?: "" }
    }

    suspend fun setLutIntensity(intensity: Float) {
        context.settingsDataStore.edit { it[Keys.LUT_INTENSITY] = intensity.coerceIn(0f, 1f) }
    }
}
