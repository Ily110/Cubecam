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

data class CameraSettings(
    val videoBitrateMbps: Int = 20,
    val previewResolution: PreviewResolution = PreviewResolution.P720,
    val compositionGuide: CompositionGuide = CompositionGuide.OFF,
    val audioEnabled: Boolean = true,
    val eisEnabled: Boolean = true,
    val activeLutId: String? = null,
    val lutIntensity: Float = 1.0f
)

private val Context.settingsDataStore by preferencesDataStore(name = "cubecam_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BITRATE_MBPS = intPreferencesKey("bitrate_mbps")
        val PREVIEW_RES = stringPreferencesKey("preview_res")
        val COMP_GUIDE = stringPreferencesKey("comp_guide")
        val AUDIO_ENABLED = booleanPreferencesKey("audio_enabled")
        val EIS_ENABLED = booleanPreferencesKey("eis_enabled")
        val ACTIVE_LUT_ID = stringPreferencesKey("active_lut_id")
        val LUT_INTENSITY = floatPreferencesKey("lut_intensity")
    }

    val settingsFlow: Flow<CameraSettings> = context.settingsDataStore.data.map { prefs ->
        val resName = prefs[Keys.PREVIEW_RES] ?: PreviewResolution.P720.name
        val guideName = prefs[Keys.COMP_GUIDE] ?: CompositionGuide.OFF.name
        CameraSettings(
            videoBitrateMbps = prefs[Keys.BITRATE_MBPS] ?: 20,
            previewResolution = runCatching { PreviewResolution.valueOf(resName) }
                .getOrDefault(PreviewResolution.P720),
            compositionGuide = runCatching { CompositionGuide.valueOf(guideName) }
                .getOrDefault(CompositionGuide.OFF),
            audioEnabled = prefs[Keys.AUDIO_ENABLED] ?: true,
            eisEnabled = prefs[Keys.EIS_ENABLED] ?: true,
            activeLutId = prefs[Keys.ACTIVE_LUT_ID]?.takeIf { it.isNotEmpty() },
            lutIntensity = (prefs[Keys.LUT_INTENSITY] ?: 1.0f).coerceIn(0f, 1f)
        )
    }

    suspend fun setBitrateMbps(mbps: Int) {
        context.settingsDataStore.edit { it[Keys.BITRATE_MBPS] = mbps }
    }

    suspend fun setPreviewResolution(res: PreviewResolution) {
        context.settingsDataStore.edit { it[Keys.PREVIEW_RES] = res.name }
    }

    suspend fun setCompositionGuide(guide: CompositionGuide) {
        context.settingsDataStore.edit { it[Keys.COMP_GUIDE] = guide.name }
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
