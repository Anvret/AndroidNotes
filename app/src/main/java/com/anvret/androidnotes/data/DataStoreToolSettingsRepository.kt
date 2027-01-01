package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.EraserSettings
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import kotlinx.coroutines.flow.first

/** One key per favorite, so that a damaged one does not take the others with it. */
private class BrushKeys(prefix: String) {
    val color = intPreferencesKey("${prefix}Color")
    val width = intPreferencesKey("${prefix}Width")
    val opacity = intPreferencesKey("${prefix}Opacity")
    val favoriteColors = favorites("${prefix}FavoriteColor")
    val favoriteWidths = favorites("${prefix}FavoriteWidth")

    private fun favorites(name: String) =
        List(AppSettings.FAVORITE_COUNTS.last) { intPreferencesKey("$name$it") }
}

private val PEN = BrushKeys("pen")
private val HIGHLIGHTER = BrushKeys("highlighter")
private val ERASER_SIZE = intPreferencesKey("eraserSize")
private val ERASER_HIGHLIGHTER_ONLY = booleanPreferencesKey("eraserHighlighterOnly")
private val LASSO_MODE = stringPreferencesKey("lassoMode")
private val LASSO_SCALES_WIDTHS = booleanPreferencesKey("lassoScalesWidths")
private val LASSO_SELECTS_IMAGES = booleanPreferencesKey("lassoSelectsImages")

/** Keeps the tools in [preferences]. A missing or impossible value is read as its default. */
class DataStoreToolSettingsRepository(private val preferences: DataStore<Preferences>) :
    ToolSettingsRepository {
    override suspend fun toolSettings(): ToolSettings = preferences.data.first().toToolSettings()

    override suspend fun update(transform: (ToolSettings) -> ToolSettings) {
        preferences.edit { it.write(transform(it.toToolSettings())) }
    }
}

private fun Preferences.toToolSettings(): ToolSettings {
    // Read as a map, because a value of another type would crash a typed read.
    val saved = asMap()
    val defaults = ToolSettings()
    return ToolSettings(
        pen = saved.brush(PEN, StrokeTool.PEN),
        highlighter = saved.brush(HIGHLIGHTER, StrokeTool.HIGHLIGHTER),
        eraser =
            EraserSettings(
                size = saved.int(ERASER_SIZE, defaults.eraser.size) { it in EraserSettings.SIZES },
                highlighterOnly =
                    saved[ERASER_HIGHLIGHTER_ONLY] as? Boolean ?: defaults.eraser.highlighterOnly,
            ),
        lassoMode = LassoMode.entries.find { it.name == saved[LASSO_MODE] } ?: defaults.lassoMode,
        lassoScalesWidths = saved[LASSO_SCALES_WIDTHS] as? Boolean ?: defaults.lassoScalesWidths,
        lassoSelectsImages = saved[LASSO_SELECTS_IMAGES] as? Boolean ?: defaults.lassoSelectsImages,
    )
}

private fun Map<Preferences.Key<*>, Any>.brush(keys: BrushKeys, tool: StrokeTool): BrushSettings {
    val defaults = BrushSettings.defaultFor(tool)
    val widths = BrushSettings.widthRange(tool)
    fun color(key: Preferences.Key<Int>, default: Int) = int(key, default) { it.isOpaque }
    fun width(key: Preferences.Key<Int>, default: Int) = int(key, default) { it in widths }
    return BrushSettings(
        color = color(keys.color, defaults.color),
        width = width(keys.width, defaults.width),
        favoriteColors = keys.favoriteColors.zip(defaults.favoriteColors, ::color),
        favoriteWidths = keys.favoriteWidths.zip(defaults.favoriteWidths, ::width),
        // The pen has none.
        opacity =
            defaults.opacity?.let { default ->
                int(keys.opacity, default) {
                    BrushSettings.percentOf(it) in BrushSettings.OPACITY_PERCENTS
                }
            },
    )
}

private inline fun Map<Preferences.Key<*>, Any>.int(
    key: Preferences.Key<Int>,
    default: Int,
    isValid: (Int) -> Boolean,
): Int = (this[key] as? Int)?.takeIf(isValid) ?: default

private val Int.isOpaque: Boolean
    get() = this ushr 24 == 0xFF

private fun MutablePreferences.write(settings: ToolSettings) {
    write(PEN, settings.pen)
    write(HIGHLIGHTER, settings.highlighter)
    this[ERASER_SIZE] = settings.eraser.size
    this[ERASER_HIGHLIGHTER_ONLY] = settings.eraser.highlighterOnly
    this[LASSO_MODE] = settings.lassoMode.name
    this[LASSO_SCALES_WIDTHS] = settings.lassoScalesWidths
    this[LASSO_SELECTS_IMAGES] = settings.lassoSelectsImages
}

private fun MutablePreferences.write(keys: BrushKeys, brush: BrushSettings) {
    this[keys.color] = brush.color
    this[keys.width] = brush.width
    brush.opacity?.let { this[keys.opacity] = it }
    keys.favoriteColors.zip(brush.favoriteColors) { key, color -> this[key] = color }
    keys.favoriteWidths.zip(brush.favoriteWidths) { key, width -> this[key] = width }
}
