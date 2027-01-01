package com.anvret.androidnotes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.AutoBackupRepository
import com.anvret.androidnotes.data.BackupRepository
import com.anvret.androidnotes.data.DataStoreAutoBackupRepository
import com.anvret.androidnotes.data.DataStoreSettingsRepository
import com.anvret.androidnotes.data.DataStoreToolSettingsRepository
import com.anvret.androidnotes.data.DataStoreToolbarRepository
import com.anvret.androidnotes.data.DeviceIdStore
import com.anvret.androidnotes.data.ImageImporter
import com.anvret.androidnotes.data.NotebookMerger
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.NotesDatabase
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.RoomTrashPurge
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.ThumbnailRepository
import com.anvret.androidnotes.data.ToolSettingsRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.data.TrashPurge
import com.anvret.androidnotes.data.assets.FileAssetRepository
import com.anvret.androidnotes.data.backup.AndroidDocumentAccess
import com.anvret.androidnotes.data.backup.AutoBackup
import com.anvret.androidnotes.data.backup.BackupCreator
import com.anvret.androidnotes.data.backup.BackupRestorer
import com.anvret.androidnotes.data.backup.BackupStore
import com.anvret.androidnotes.data.backup.DocumentBackupStorage
import com.anvret.androidnotes.data.backup.FolderBackupRepository
import com.anvret.androidnotes.data.images.AndroidImageCodec
import com.anvret.androidnotes.data.images.ContentImageSource
import com.anvret.androidnotes.data.images.FileImageImporter
import com.anvret.androidnotes.data.merge.RoomNotebookMerger
import com.anvret.androidnotes.data.openPreferences
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.thumbnails.FileThumbnailRepository
import com.anvret.androidnotes.export.DownloadsFolder
import com.anvret.androidnotes.export.ExportNames
import com.anvret.androidnotes.export.NotebookExporter
import com.anvret.androidnotes.export.PdfExportDocument
import com.anvret.androidnotes.export.PdfNotebookExporter
import com.anvret.androidnotes.export.pdfStrokeRenderer
import com.anvret.androidnotes.ink.WebpThumbnailPainter
import com.anvret.androidnotes.ui.theme.appColorsFor
import com.anvret.androidnotes.ui.theme.pageColors
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * Builds the objects shared by the whole app. The [AndroidNotesApp] owns the only instance, and the
 * [scope] of the work that goes on after a screen is closed.
 */
class AppContainer(context: Context, scope: CoroutineScope) {
    private val database = NotesDatabase.open(context, "notes.db")

    private val notebooksDirectory = File(context.filesDir, "notebooks")

    /** Everything kept in DataStore. Two instances on the same file would fail: share this one. */
    val preferences: DataStore<Preferences> = openPreferences {
        context.preferencesDataStoreFile("settings")
    }

    val deviceIdStore = DeviceIdStore(preferences)

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(preferences)

    val toolbarRepository: ToolbarRepository = DataStoreToolbarRepository(preferences)

    val toolSettingsRepository: ToolSettingsRepository =
        DataStoreToolSettingsRepository(preferences)

    /** One instance for the whole app: it holds the single writer of each page (ADR 0002). */
    val strokeRepository: StrokeRepository = JournalStrokeRepository(notebooksDirectory)

    /** One instance for the whole app: it knows which imports are running. */
    val assetRepository: AssetRepository =
        FileAssetRepository(
            File(context.filesDir, "assets"),
            notebooksDirectory,
            database.assetDao(),
        )

    /** One instance for the whole app: it knows which copies are in use. */
    val imageImporter: ImageImporter =
        FileImageImporter(
            File(context.cacheDir, "import"),
            assetRepository,
            ContentImageSource(context.contentResolver),
            AndroidImageCodec,
        )

    private val roomNotebookRepository =
        RoomNotebookRepository(database.notebookDao(), deviceIdStore, strokeRepository)

    /** One instance for the whole app: it runs the page actions one at a time. */
    val notebookRepository: NotebookRepository = roomNotebookRepository

    /** One instance for the whole app: it draws one thumbnail at a time. */
    val thumbnailRepository: ThumbnailRepository =
        FileThumbnailRepository(
            File(context.cacheDir, "thumbnails"),
            strokeRepository,
            assetRepository,
            // The paper is the same in both modes: the painter shows it in the right theme.
            WebpThumbnailPainter(appColorsFor(dark = false).pageColors),
        )

    val trashPurge: TrashPurge =
        RoomTrashPurge(
            database.trashDao(),
            strokeRepository,
            thumbnailsDirectory = File(context.cacheDir, "thumbnails"),
            assetRepository,
        )

    val notebookExporter: NotebookExporter =
        PdfNotebookExporter(
            DownloadsFolder(context.contentResolver),
            notebookRepository,
            strokeRepository,
            assetRepository,
            settingsRepository,
            ExportNames(
                untitled = context.getString(R.string.notebook_untitled),
                ofPage = { title, number ->
                    context.getString(R.string.export_page_file_name, title, number)
                },
            ),
        ) { strokeStyle, pageCount ->
            // Always light, whatever the theme.
            PdfExportDocument(
                appColorsFor(dark = false).pageColors,
                pdfStrokeRenderer(strokeStyle),
                pageCount,
            )
        }

    val openNotebooks = OpenNotebooks(notebookRepository, scope)

    /** One instance for the whole app: it runs one merge at a time. */
    val notebookMerger: NotebookMerger =
        RoomNotebookMerger(
            database.notebookDao(),
            roomNotebookRepository,
            strokeRepository,
            assetRepository,
            trashPurge,
            openNotebooks,
        )

    /** One instance for the whole app: it runs one backup or restore at a time. */
    val backupRepository: BackupRepository =
        FolderBackupRepository(
            BackupStore(preferences),
            DocumentBackupStorage(AndroidDocumentAccess(context.contentResolver)),
            BackupCreator(
                database.notebookDao(),
                roomNotebookRepository,
                strokeRepository,
                assetRepository,
                openNotebooks,
                deviceIdStore::get,
            ),
            BackupRestorer(database.notebookDao(), assetRepository, notebookMerger),
            scope,
        )

    val autoBackupRepository: AutoBackupRepository = DataStoreAutoBackupRepository(preferences)

    /** Run by [AutoBackupWorker]. */
    internal val autoBackup = AutoBackup(backupRepository, autoBackupRepository)

    internal val autoBackupScheduler = WorkManagerAutoBackupScheduler(context)
}
