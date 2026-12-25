package com.youngiid.quizlens.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "quizlens_prefs")

data class NormalizedRoi(
    val left: Float = 0.05f,
    val top: Float = 0.14f,
    val right: Float = 0.95f,
    val bottom: Float = 0.72f
)

data class AppSettings(
    val roiEnabled: Boolean = false,
    val roi: NormalizedRoi = NormalizedRoi(),
    val highConfidenceThreshold: Double = 0.78,
    val mediumConfidenceThreshold: Double = 0.55,
    val highlightDurationMs: Long = 4500L,
    val autoHideResultCardMs: Long = 0L // 0 = manual close or until next scan
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val ROI_ENABLED = booleanPreferencesKey("roi_enabled")
        val ROI_LEFT = floatPreferencesKey("roi_left")
        val ROI_TOP = floatPreferencesKey("roi_top")
        val ROI_RIGHT = floatPreferencesKey("roi_right")
        val ROI_BOTTOM = floatPreferencesKey("roi_bottom")
        val HIGH_CONFIDENCE = doublePreferencesKey("high_confidence_threshold")
        val MEDIUM_CONFIDENCE = doublePreferencesKey("medium_confidence_threshold")
        val HIGHLIGHT_DURATION_MS = longPreferencesKey("highlight_duration_ms")
        val AUTO_HIDE_CARD_MS = longPreferencesKey("auto_hide_card_ms")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            roiEnabled = prefs[Keys.ROI_ENABLED] ?: false,
            roi = NormalizedRoi(
                left = (prefs[Keys.ROI_LEFT] ?: 0.05f).coerceIn(0f, 0.9f),
                top = (prefs[Keys.ROI_TOP] ?: 0.14f).coerceIn(0f, 0.9f),
                right = (prefs[Keys.ROI_RIGHT] ?: 0.95f).coerceIn(0.1f, 1f),
                bottom = (prefs[Keys.ROI_BOTTOM] ?: 0.72f).coerceIn(0.1f, 1f)
            ),
            highConfidenceThreshold = prefs[Keys.HIGH_CONFIDENCE] ?: 0.78,
            mediumConfidenceThreshold = prefs[Keys.MEDIUM_CONFIDENCE] ?: 0.55,
            highlightDurationMs = prefs[Keys.HIGHLIGHT_DURATION_MS] ?: 4500L,
            autoHideResultCardMs = prefs[Keys.AUTO_HIDE_CARD_MS] ?: 0L
        )
    }

    suspend fun setRoiEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ROI_ENABLED] = enabled }
    }

    suspend fun saveRoi(roi: NormalizedRoi) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ROI_LEFT] = roi.left.coerceIn(0f, 0.9f)
            prefs[Keys.ROI_TOP] = roi.top.coerceIn(0f, 0.9f)
            prefs[Keys.ROI_RIGHT] = roi.right.coerceIn(0.1f, 1f)
            prefs[Keys.ROI_BOTTOM] = roi.bottom.coerceIn(0.1f, 1f)
        }
    }

    suspend fun updateThresholds(high: Double, medium: Double) {
        context.dataStore.edit { prefs ->
            prefs[Keys.HIGH_CONFIDENCE] = high.coerceIn(0.60, 0.95)
            prefs[Keys.MEDIUM_CONFIDENCE] = medium.coerceIn(0.35, high - 0.05)
        }
    }

    suspend fun updateHighlightDuration(durationMs: Long) {
        context.dataStore.edit { prefs ->
            prefs[Keys.HIGHLIGHT_DURATION_MS] = durationMs.coerceIn(1500L, 15000L)
        }
    }
}
