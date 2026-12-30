package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anvret.androidnotes.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val FAVORITE_COUNT = intPreferencesKey("favoriteCount")
private val SHOW_RULER_BUTTON = booleanPreferencesKey("showRulerButton")
private val STYLUS_BUTTON_MODE = stringPreferencesKey("stylusButtonMode")
private val SCRIBBLE_TO_ERASE = booleanPreferencesKey("scribbleToErase")
private val THEME = stringPreferencesKey("theme")
private val DEFAULT_FORMAT = stringPreferencesKey("defaultFormat")
private val DEFAULT_ORIENTATION = stringPreferencesKey("defaultOrientation")
private val DEFAULT_BACKGROUND = stringPreferencesKey("defaultBackground")
private val PDF_STROKE_STYLE = stringPreferencesKey("pdfStrokeStyle")

/** Keeps the settings in [preferences]. A missing or unknown value is read as its default. */
class DataStoreSettingsRepository(private val preferences: DataStore<Preferences>) :
    SettingsRepository {
    // The file holds other values too: their changes are not changes of the settings.
    override val settings: Flow<AppSettings> =
        preferences.data.map { it.toAppSettings() }.distinctUntilChanged()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        preferences.edit { it.write(transform(it.toAppSettings())) }
    }
}

private fun Preferences.toAppSettings(): AppSettings {
    val defaults = AppSettings()
    return AppSettings(
        favoriteCount =
            (this[FAVORITE_COUNT] ?: defaults.favoriteCount).coerceIn(AppSettings.FAVORITE_COUNTS),
        showRulerButton = this[SHOW_RULER_BUTTON] ?: defaults.showRulerButton,
        stylusButtonMode = enumOf(STYLUS_BUTTON_MODE, defaults.stylusButtonMode),
        scribbleToErase = this[SCRIBBLE_TO_ERASE] ?: defaults.scribbleToErase,
        theme = enumOf(THEME, defaults.theme),
        defaultFormat = enumOf(DEFAULT_FORMAT, defaults.defaultFormat),
        defaultOrientation = enumOf(DEFAULT_ORIENTATION, defaults.defaultOrientation),
        defaultBackground = enumOf(DEFAULT_BACKGROUND, defaults.defaultBackground),
        pdfStrokeStyle = enumOf(PDF_STROKE_STYLE, defaults.pdfStrokeStyle),
    )
}

private fun MutablePreferences.write(settings: AppSettings) {
    this[FAVORITE_COUNT] = settings.favoriteCount
    this[SHOW_RULER_BUTTON] = settings.showRulerButton
    this[STYLUS_BUTTON_MODE] = settings.stylusButtonMode.name
    this[SCRIBBLE_TO_ERASE] = settings.scribbleToErase
    this[THEME] = settings.theme.name
    this[DEFAULT_FORMAT] = settings.defaultFormat.name
    this[DEFAULT_ORIENTATION] = settings.defaultOrientation.name
    this[DEFAULT_BACKGROUND] = settings.defaultBackground.name
    this[PDF_STROKE_STYLE] = settings.pdfStrokeStyle.name
}

private inline fun <reified T : Enum<T>> Preferences.enumOf(
    key: Preferences.Key<String>,
    default: T,
): T {
    val name = this[key]
    return enumValues<T>().find { it.name == name } ?: default
}
