package ru.match3helper.overlay.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import ru.match3helper.overlay.model.AppSettings
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.ColorPalettePreset
import ru.match3helper.overlay.model.NormalizedPoint
import ru.match3helper.overlay.model.OperationMode

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "match3_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val CONFIDENCE_THRESHOLD = floatPreferencesKey("confidence_threshold")
        val ROWS = intPreferencesKey("rows")
        val COLS = intPreferencesKey("cols")
        val PALETTE = stringPreferencesKey("palette")
        val ANIMATION_DELAY_MS = longPreferencesKey("animation_delay_ms")
        val SWIPE_DURATION_MS = longPreferencesKey("swipe_duration_ms")
        val MAX_SEARCH_DEPTH = intPreferencesKey("max_search_depth")
        val SEARCH_TIMEOUT_MS = longPreferencesKey("search_timeout_ms")
        val OPERATION_MODE = stringPreferencesKey("operation_mode")
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val ACTIVE_PROFILE = stringPreferencesKey("active_profile")
        val CALIBRATION_PROFILES_JSON = stringPreferencesKey("calibration_profiles_json")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            confidenceThreshold = prefs[Keys.CONFIDENCE_THRESHOLD] ?: 0.62f,
            rows = (prefs[Keys.ROWS] ?: 8).coerceIn(5, 12),
            cols = (prefs[Keys.COLS] ?: 8).coerceIn(5, 12),
            palettePreset = ColorPalettePreset.fromId(prefs[Keys.PALETTE] ?: "standard"),
            animationDelayMs = (prefs[Keys.ANIMATION_DELAY_MS] ?: 950L).coerceIn(300L, 4000L),
            swipeDurationMs = (prefs[Keys.SWIPE_DURATION_MS] ?: 220L).coerceIn(100L, 800L),
            maxSearchDepth = (prefs[Keys.MAX_SEARCH_DEPTH] ?: 2).coerceIn(1, 3),
            searchTimeoutMs = (prefs[Keys.SEARCH_TIMEOUT_MS] ?: 600L).coerceIn(300L, 800L),
            operationMode = if (prefs[Keys.OPERATION_MODE] == OperationMode.AUTO_PLAY.name) {
                OperationMode.AUTO_PLAY
            } else {
                OperationMode.HINTS_ONLY
            },
            languageCode = prefs[Keys.LANGUAGE_CODE] ?: "ru",
            activeProfileName = prefs[Keys.ACTIVE_PROFILE] ?: "default_browser"
        )
    }

    val activeCalibrationFlow: Flow<CalibrationProfile> = context.dataStore.data.map { prefs ->
        val profileName = prefs[Keys.ACTIVE_PROFILE] ?: "default_browser"
        val jsonStr = prefs[Keys.CALIBRATION_PROFILES_JSON] ?: "{}"
        val fallbackRows = (prefs[Keys.ROWS] ?: 8).coerceIn(5, 12)
        val fallbackCols = (prefs[Keys.COLS] ?: 8).coerceIn(5, 12)
        parseProfile(jsonStr, profileName, fallbackRows, fallbackCols)
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val current = AppSettings(
                confidenceThreshold = prefs[Keys.CONFIDENCE_THRESHOLD] ?: 0.62f,
                rows = prefs[Keys.ROWS] ?: 8,
                cols = prefs[Keys.COLS] ?: 8,
                palettePreset = ColorPalettePreset.fromId(prefs[Keys.PALETTE] ?: "standard"),
                animationDelayMs = prefs[Keys.ANIMATION_DELAY_MS] ?: 950L,
                swipeDurationMs = prefs[Keys.SWIPE_DURATION_MS] ?: 220L,
                maxSearchDepth = prefs[Keys.MAX_SEARCH_DEPTH] ?: 2,
                searchTimeoutMs = prefs[Keys.SEARCH_TIMEOUT_MS] ?: 600L,
                operationMode = if (prefs[Keys.OPERATION_MODE] == OperationMode.AUTO_PLAY.name) {
                    OperationMode.AUTO_PLAY
                } else {
                    OperationMode.HINTS_ONLY
                },
                languageCode = prefs[Keys.LANGUAGE_CODE] ?: "ru",
                activeProfileName = prefs[Keys.ACTIVE_PROFILE] ?: "default_browser"
            )
            val updated = transform(current)
            prefs[Keys.CONFIDENCE_THRESHOLD] = updated.confidenceThreshold
            prefs[Keys.ROWS] = updated.rows.coerceIn(5, 12)
            prefs[Keys.COLS] = updated.cols.coerceIn(5, 12)
            prefs[Keys.PALETTE] = updated.palettePreset.id
            prefs[Keys.ANIMATION_DELAY_MS] = updated.animationDelayMs.coerceIn(300L, 4000L)
            prefs[Keys.SWIPE_DURATION_MS] = updated.swipeDurationMs.coerceIn(100L, 800L)
            prefs[Keys.MAX_SEARCH_DEPTH] = updated.maxSearchDepth.coerceIn(1, 3)
            prefs[Keys.SEARCH_TIMEOUT_MS] = updated.searchTimeoutMs.coerceIn(300L, 800L)
            prefs[Keys.OPERATION_MODE] = updated.operationMode.name
            prefs[Keys.LANGUAGE_CODE] = updated.languageCode
            prefs[Keys.ACTIVE_PROFILE] = updated.activeProfileName
        }
    }

    suspend fun saveCalibrationProfile(profile: CalibrationProfile) {
        context.dataStore.edit { prefs ->
            val root = runCatching {
                JSONObject(prefs[Keys.CALIBRATION_PROFILES_JSON] ?: "{}")
            }.getOrDefault(JSONObject())

            val obj = JSONObject().apply {
                put("tlX", profile.topLeft.x.toDouble())
                put("tlY", profile.topLeft.y.toDouble())
                put("trX", profile.topRight.x.toDouble())
                put("trY", profile.topRight.y.toDouble())
                put("brX", profile.bottomRight.x.toDouble())
                put("brY", profile.bottomRight.y.toDouble())
                put("blX", profile.bottomLeft.x.toDouble())
                put("blY", profile.bottomLeft.y.toDouble())
                put("rows", profile.rows)
                put("cols", profile.cols)
            }
            root.put(profile.profileName, obj)
            prefs[Keys.CALIBRATION_PROFILES_JSON] = root.toString()
            prefs[Keys.ACTIVE_PROFILE] = profile.profileName
            prefs[Keys.ROWS] = profile.rows
            prefs[Keys.COLS] = profile.cols
        }
    }

    private fun parseProfile(
        jsonStr: String,
        profileName: String,
        fallbackRows: Int,
        fallbackCols: Int
    ): CalibrationProfile {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return CalibrationProfile(
            profileName = profileName,
            rows = fallbackRows,
            cols = fallbackCols
        )
        val obj = root.optJSONObject(profileName) ?: return CalibrationProfile(
            profileName = profileName,
            rows = fallbackRows,
            cols = fallbackCols
        )
        return CalibrationProfile(
            profileName = profileName,
            topLeft = NormalizedPoint(obj.optDouble("tlX", 0.08).toFloat(), obj.optDouble("tlY", 0.24).toFloat()),
            topRight = NormalizedPoint(obj.optDouble("trX", 0.92).toFloat(), obj.optDouble("trY", 0.24).toFloat()),
            bottomRight = NormalizedPoint(obj.optDouble("brX", 0.92).toFloat(), obj.optDouble("brY", 0.72).toFloat()),
            bottomLeft = NormalizedPoint(obj.optDouble("blX", 0.08).toFloat(), obj.optDouble("blY", 0.72).toFloat()),
            rows = obj.optInt("rows", fallbackRows).coerceIn(5, 12),
            cols = obj.optInt("cols", fallbackCols).coerceIn(5, 12)
        )
    }
}
