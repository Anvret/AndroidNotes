package com.anvret.androidnotes.ui.settings

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ThemeMode
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val repository = FakeSettingsRepository()
    private val viewModel by lazy { SettingsViewModel(repository) }

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `every change is saved and shown`() {
        viewModel.setFavoriteCount(5)
        viewModel.setShowRulerButton(true)
        viewModel.setStylusButtonMode(StylusButtonMode.PRESS)
        viewModel.setScribbleToErase(false)
        viewModel.setTheme(ThemeMode.DARK)
        viewModel.setDefaultFormat(PageFormat.A5)
        viewModel.setDefaultOrientation(PageOrientation.LANDSCAPE)
        viewModel.setDefaultBackground(PageBackground.GRID)
        viewModel.setPdfStrokeStyle(PdfStrokeStyle.LINE)

        val expected =
            AppSettings(
                favoriteCount = 5,
                showRulerButton = true,
                stylusButtonMode = StylusButtonMode.PRESS,
                scribbleToErase = false,
                theme = ThemeMode.DARK,
                defaultFormat = PageFormat.A5,
                defaultOrientation = PageOrientation.LANDSCAPE,
                defaultBackground = PageBackground.GRID,
                pdfStrokeStyle = PdfStrokeStyle.LINE,
            )
        assertEquals(expected, repository.saved.value)
        assertEquals(SettingsUiState(expected), state)
    }

    @Test
    fun `the number of favorites stays within its bounds`() {
        viewModel.setFavoriteCount(0)
        assertEquals(AppSettings.FAVORITE_COUNTS.first, repository.saved.value.favoriteCount)

        viewModel.setFavoriteCount(100)
        assertEquals(AppSettings.FAVORITE_COUNTS.last, repository.saved.value.favoriteCount)
    }

    @Test
    fun `a change that cannot be saved is reported and not shown`() {
        assertEquals(AppSettings(), state.settings)
        repository.failure = IOException("disk full")

        viewModel.setTheme(ThemeMode.DARK)

        assertTrue(state.saveFailed)
        assertEquals(AppSettings(), state.settings)
        viewModel.onErrorShown()
        assertFalse(state.saveFailed)
    }

    @Test
    fun `settings that cannot be read can be loaded again`() {
        repository.failure = IOException("unreadable")
        assertTrue(state.loadFailed)

        repository.failure = null
        viewModel.load()

        assertEquals(SettingsUiState(AppSettings()), state)
    }
}
