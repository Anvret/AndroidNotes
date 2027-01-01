package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.data.proto.BackupEntry
import com.anvret.androidnotes.data.proto.BackupHeader
import com.anvret.androidnotes.data.proto.BackupManifest
import com.anvret.androidnotes.data.proto.BackupNotebook
import com.anvret.androidnotes.data.proto.BackupPage
import com.anvret.androidnotes.data.strokes.toBytes
import com.anvret.androidnotes.data.strokes.toUuid
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import java.util.UUID
import okio.ByteString
import okio.ByteString.Companion.decodeHex

/*
 * A backup is a ZIP file with these entries, in this order:
 * 1. HEADER_ENTRY (BackupHeader)
 * 2. pages/<pageId>.pb: the page files, with their journal merged in. A page without ink has none.
 *    damaged/<pageId>.pb and .journal: the files that could not be read entirely, as they were.
 * 3. assets/<sha256>, or damaged/<sha256> for a file that is not what its name says.
 * 4. MANIFEST_ENTRY (BackupManifest)
 */

/** Version 1 of a backup can hold page files of any version that the app reads. */
internal const val BACKUP_VERSION = 1

internal const val HEADER_ENTRY = "androidnotes-backup"
internal const val MANIFEST_ENTRY = "manifest"

private const val HASH_SIZE = 32

/** What our entries are called. The name of an entry is never used as a path. */
private val ENTRY_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*")
private const val MAX_NAME_LENGTH = 200

internal fun isEntryName(name: String): Boolean =
    name.length <= MAX_NAME_LENGTH && ENTRY_NAME.matches(name)

internal fun pageEntry(pageId: UUID) = "pages/$pageId.pb"

internal fun assetEntry(hash: AssetHash) = "assets/${hash.value}"

internal fun damagedPageEntry(pageId: UUID, kind: PageFileKind) =
    "damaged/$pageId.${kind.extension}"

internal fun damagedAssetEntry(hash: AssetHash) = "damaged/${hash.value}"

/** The page of an entry, or null if it is not a page file. */
internal fun pageOfEntry(name: String): UUID? =
    name
        .takeIf { it.startsWith("pages/") && it.endsWith(".pb") }
        ?.removeSurrounding("pages/", ".pb")
        ?.let { text -> UUID.fromString(text).takeIf { it.toString() == text } }

/** The hash that the name of an entry gives to its content, or null if it is not an asset. */
internal fun assetOfEntry(name: String): AssetHash? =
    name.takeIf { it.startsWith("assets/") }?.let { AssetHash(it.removePrefix("assets/")) }

internal data class Header(
    val createdAt: Long,
    val isAutomatic: Boolean,
    val deviceId: UUID,
    val version: Int = BACKUP_VERSION,
)

/** The content of [MANIFEST_ENTRY]. */
internal data class Manifest(
    val header: Header,
    val notebooks: List<SavedNotebook>,
    /** By name: every entry except the first and the last one. */
    val entries: Map<String, SavedEntry>,
) {
    /** The entries that are good assets. */
    val assets: Set<AssetHash>
        get() = entries.keys.mapNotNullTo(LinkedHashSet()) { assetOfEntry(it) }
}

internal data class SavedNotebook(val notebook: Notebook, val pages: List<SavedPage>)

internal data class SavedPage(
    val page: Page,
    /** It could not be read. Its files are entries named by [damagedPageEntry]. */
    val isUnreadable: Boolean = false,
    /**
     * All the assets it uses, as the rows of this device say, with its source and the images of its
     * file. Empty in a backup made before this field.
     */
    val assets: Set<AssetHash> = emptySet(),
)

/** @property sha256 in lower case hexadecimal digits */
internal data class SavedEntry(val size: Long, val sha256: String)

internal fun Header.encode(): ByteArray = toMessage().encode()

internal fun Manifest.encode(): ByteArray =
    BackupManifest(
            header_ = header.toMessage(),
            notebooks = notebooks.map { it.toMessage() },
            entries =
                entries.map { (name, entry) ->
                    BackupEntry(name, entry.size, entry.sha256.decodeHex())
                },
        )
        .encode()

/** @throws BackupException if it comes from a newer version of the app, or is damaged */
internal fun decodeHeader(bytes: ByteArray): Header = orDamaged {
    BackupHeader.ADAPTER.decode(bytes).toModel()
}

/** @throws BackupException if it comes from a newer version of the app, or is damaged */
internal fun decodeManifest(bytes: ByteArray): Manifest = orDamaged {
    val manifest = BackupManifest.ADAPTER.decode(bytes)
    val header = requireNotNull(manifest.header_) { "No header" }.toModel()
    val notebooks = manifest.notebooks.map { it.toModel() }
    val entries = LinkedHashMap<String, SavedEntry>()
    for (entry in manifest.entries) {
        require(entry.sha256.size == HASH_SIZE) { "Not a SHA-256" }
        val previous = entries.put(entry.name, SavedEntry(entry.size, entry.sha256.hex()))
        require(previous == null) { "${entry.name} is there twice" }
    }
    val ids = notebooks.map { it.notebook.id } + notebooks.flatMap { it.pages }.map { it.page.id }
    require(ids.toSet().size == ids.size) { "An ID is there twice" }
    Manifest(header, notebooks, entries)
}

/** Damaged bytes can hold any value: whatever [read] throws, the backup is refused. */
internal inline fun <T> orDamaged(read: () -> T): T =
    try {
        read()
    } catch (e: BackupException) {
        throw e
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        throw BackupException(BackupError.DAMAGED, e)
    }

private fun Header.toMessage() =
    BackupHeader(
        backup_version = version,
        created_at = createdAt,
        automatic = isAutomatic,
        device_id = deviceId.toBytes(),
    )

private fun BackupHeader.toModel(): Header {
    if (backup_version > BACKUP_VERSION) throw BackupException(BackupError.NEWER)
    require(backup_version > 0) { "No backup version" }
    return Header(created_at, automatic, device_id.toUuid(), backup_version)
}

private fun SavedNotebook.toMessage() =
    BackupNotebook(
        id = notebook.id.toBytes(),
        title = notebook.title,
        default_format = notebook.defaultFormat.name,
        default_orientation = notebook.defaultOrientation.name,
        default_background = notebook.defaultBackground.name,
        created_at = notebook.createdAt,
        updated_at = notebook.updatedAt,
        deleted_at = notebook.deletedAt,
        device_id = notebook.deviceId.toBytes(),
        pages = pages.map { it.toMessage() },
    )

private fun BackupNotebook.toModel(): SavedNotebook {
    // The mark of a purge that has started: such a notebook is never saved.
    require(deleted_at != 0L) { "A notebook that is being purged" }
    val notebook =
        Notebook(
            id = id.toUuid(),
            title = title,
            defaultFormat = PageFormat.valueOf(default_format),
            defaultOrientation = PageOrientation.valueOf(default_orientation),
            defaultBackground = PageBackground.valueOf(default_background),
            createdAt = created_at,
            updatedAt = updated_at,
            deletedAt = deleted_at,
            deviceId = device_id.toUuid(),
        )
    return SavedNotebook(notebook, pages.map { it.toModel(notebook.id) })
}

private fun SavedPage.toMessage() =
    BackupPage(
        id = page.id.toBytes(),
        order_key = page.orderKey.value,
        format = page.format.name,
        orientation = page.orientation.name,
        background = page.background.name,
        created_at = page.createdAt,
        updated_at = page.updatedAt,
        deleted_at = page.deletedAt,
        device_id = page.deviceId.toBytes(),
        width_mm = page.size.widthMm,
        height_mm = page.size.heightMm,
        source_hash = page.source?.hash?.value?.decodeHex() ?: ByteString.EMPTY,
        source_kind = page.source?.kind?.name.orEmpty(),
        source_page_index = page.source?.pageIndex,
        unreadable = isUnreadable,
        asset_hashes = assets.map { it.value.decodeHex() },
    )

private fun BackupPage.toModel(notebookId: UUID): SavedPage {
    require(width_mm.isFinite() && height_mm.isFinite() && width_mm > 0 && height_mm > 0) {
        "Invalid size: $width_mm x $height_mm"
    }
    val source =
        if (source_kind.isEmpty()) {
            require(source_hash.size == 0) { "A source without its kind" }
            null
        } else {
            val hash = AssetHash(source_hash.hex())
            PageSource(hash, PageSourceKind.valueOf(source_kind), source_page_index)
        }
    val page =
        Page(
            id = id.toUuid(),
            notebookId = notebookId,
            orderKey = FractionalIndex(order_key),
            format = PageFormat.valueOf(format),
            orientation = PageOrientation.valueOf(orientation),
            background = PageBackground.valueOf(background),
            createdAt = created_at,
            updatedAt = updated_at,
            deletedAt = deleted_at,
            deviceId = device_id.toUuid(),
            size = PageSize(width_mm, height_mm),
            source = source,
        )
    val assets =
        asset_hashes.mapTo(LinkedHashSet()) {
            require(it.size == HASH_SIZE) { "Not a SHA-256" }
            AssetHash(it.hex())
        }
    return SavedPage(page, unreadable, assets)
}
