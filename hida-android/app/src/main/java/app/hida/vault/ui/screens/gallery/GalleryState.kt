package app.hida.vault.ui.screens.gallery

import android.net.Uri
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import app.hida.vault.core.AppearanceKey
import app.hida.vault.core.MediaFile
import app.hida.vault.core.VaultFolder
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.nav.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The three sections of the vault. A file's kind decides its section; a folder belongs to one. */
enum class GalleryTab(
    val title: String,
    /** Stored with each folder ([VaultFolder.section]). Never change these three values. */
    val section: String,
    /** In the bottom bar, and on its page while that is empty. */
    val icon: ImageVector,
    val emptyTitle: String,
    val emptyBody: String,
    val searchHint: String,
) {
    Photos(
        "Gallery", VaultFolder.SECTION_GALLERY, HidaIcons.NavGallery,
        "No photos or videos", "Tap + to move some here. They leave your phone’s storage and are locked away.", "Search photos and videos",
    ),
    Audio(
        "Audio", VaultFolder.SECTION_AUDIO, HidaIcons.NavAudio,
        "No audio", "Tap + to move recordings or music here from your phone’s storage.", "Search audio",
    ),
    Docs(
        "Document", VaultFolder.SECTION_DOCUMENTS, HidaIcons.NavDocuments,
        "No documents", "Tap + to move PDFs, notes or any other file here from your phone’s storage.", "Search documents",
    ),
}

/** Where each section's sort order is stored, and whether it shows a list. */
private val GalleryTab.sortKey: AppearanceKey
    get() = when (this) {
        GalleryTab.Photos -> AppearanceKey.SORT_GALLERY
        GalleryTab.Audio -> AppearanceKey.SORT_AUDIO
        GalleryTab.Docs -> AppearanceKey.SORT_DOCUMENTS
    }
private val GalleryTab.listKey: AppearanceKey?
    get() = when (this) {
        GalleryTab.Photos -> null // always a grid
        GalleryTab.Audio -> AppearanceKey.LIST_AUDIO
        GalleryTab.Docs -> AppearanceKey.LIST_DOCUMENTS
    }

val MediaFile.isImage: Boolean get() = !isVideo && !isAudio && !isDocument

val MediaFile.tab: GalleryTab
    get() = when {
        isAudio -> GalleryTab.Audio
        isDocument -> GalleryTab.Docs
        else -> GalleryTab.Photos
    }

enum class SortOrder(val label: String) {
    Newest("Newest first"),
    Oldest("Oldest first"),
    NameAz("Name, A to Z"),
    NameZa("Name, Z to A"),
    Largest("Largest first"),
    Smallest("Smallest first");

    val byDate: Boolean get() = this == Newest || this == Oldest

    fun sort(files: List<MediaFile>): List<MediaFile> = when (this) {
        Newest -> files.sortedByDescending { it.lastModified }
        Oldest -> files.sortedBy { it.lastModified }
        NameAz -> files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
        NameZa -> files.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.displayName })
        Largest -> files.sortedByDescending { it.size }
        Smallest -> files.sortedBy { it.size }
    }
}

/** What the photo viewer shows: the pictures and videos of the open grid, in its order. */
class ViewerRequest(val files: List<MediaFile>, start: Int) {
    /** The page on show; kept here so the viewer returns to it after a video was played. */
    var page: Int = start
    /** The opening motion has run (it runs once, not again after coming back from a video). */
    var opened: Boolean = false
}

/** A job over many files: [verb] is "Moving in" or "Moving out". */
@Stable
class LongJob(val verb: String, val total: Int) {
    var done by mutableIntStateOf(0)
    var cancelled = false
}

/**
 * Files taken off the screen by Delete, still on disk until [job] runs out or Undo cancels it;
 * [onUndo] then tells the vault that they stay.
 */
class PendingDelete(val paths: Set<String>, val job: Job, val onUndo: () -> Unit)

/** [uris] were picked for [folderId] of [tab] and wait for the permission that shows their location. */
class LocationHidden(val uris: List<Uri>, val tab: GalleryTab, val folderId: String?)

/**
 * Everything the gallery remembers while a viewer or Settings is on top of it, and what the
 * viewers share with it (the play queue, resume positions). Lives in AppState, which makes a new
 * one at every lock, so nothing here outlives the unlocked vault but the choices it hands to [store].
 */
@Stable
class GalleryUiState(
    /** Reads and writes the choices that do outlive it: sort order, list or grid, and how many thumbnails go across. */
    private val stored: (AppearanceKey) -> String? = { null },
    private val store: (AppearanceKey, String) -> Unit = { _, _ -> },
) {
    var tab by mutableStateOf(GalleryTab.Photos)

    /** The folder open in each section; absent at the section's root. */
    private val openFolders = mutableStateMapOf<GalleryTab, String>()
    val folderId: String? get() = openFolders[tab]
    fun folderIdOf(tab: GalleryTab): String? = openFolders[tab]
    fun openFolder(id: String?) {
        if (id == null) openFolders.remove(tab) else openFolders[tab] = id
    }

    var folders by mutableStateOf<List<VaultFolder>>(emptyList())
    var foldersLoaded by mutableStateOf(false)

    /** Thumbnails across the width of a phone held upright (2 to 6). */
    private var across by mutableIntStateOf(
        stored(AppearanceKey.GALLERY_COLUMNS)?.toIntOrNull()?.takeIf { it in MIN_COLUMNS..MAX_COLUMNS } ?: 3,
    )
    var columns: Int
        get() = across
        set(value) {
            across = value
            store(AppearanceKey.GALLERY_COLUMNS, value.toString())
        }

    private val listViews = mutableStateMapOf<GalleryTab, Boolean>().apply {
        for (tab in GalleryTab.entries) tab.listKey?.let(stored)?.toBooleanStrictOrNull()?.let { put(tab, it) }
    }
    /** Audio and documents open as a list; the gallery is always a grid. */
    fun isList(tab: GalleryTab): Boolean = tab != GalleryTab.Photos && (listViews[tab] ?: true)
    fun setList(tab: GalleryTab, list: Boolean) {
        listViews[tab] = list
        tab.listKey?.let { store(it, list.toString()) }
    }

    private val sorts = mutableStateMapOf<GalleryTab, SortOrder>().apply {
        // A name that is not known (stored by a later version) counts as never set.
        for (tab in GalleryTab.entries) SortOrder.entries.firstOrNull { it.name == stored(tab.sortKey) }?.let { put(tab, it) }
    }
    fun sortOf(tab: GalleryTab): SortOrder = sorts[tab] ?: SortOrder.Newest
    fun setSort(tab: GalleryTab, order: SortOrder) {
        sorts[tab] = order
        store(tab.sortKey, order.name)
    }

    var searching by mutableStateOf(false)
    var query by mutableStateOf("")

    /** Deleted but still inside the Undo window: not shown anywhere. */
    var hidden by mutableStateOf<Set<String>>(emptySet())
        private set
    var pendingDelete by mutableStateOf<PendingDelete?>(null)
        private set

    /** Files that have just arrived: their tiles carry a mark for a moment. */
    var marked by mutableStateOf<Set<String>>(emptySet())

    /** The photo viewer, drawn over the gallery so a picture can open from its thumbnail. */
    var viewer by mutableStateOf<ViewerRequest?>(null)
    /** True while a black, full-screen viewer covers the gallery: system-bar icons go light. */
    var immersive by mutableStateOf(false)

    /** Paths the video and audio players step through with next and previous. */
    var queue: List<String> = emptyList()
    /** Where each video or long recording stopped, so it resumes there until the vault locks. */
    val resume = HashMap<String, Long>()
    /** PDF pages shown light-on-dark; null follows the theme. */
    var pdfDarkPages by mutableStateOf<Boolean?>(null)

    /** Android 8 and 9: files waiting for the user to pick the folder "Move out" writes to. */
    var moveOutWaiting by mutableStateOf<List<String>?>(null)
    /** The folder picked for that, kept until the vault locks. */
    var moveOutTree: Uri? = null

    /** The folder files were last picked in, where the file picker opens again until the vault locks. */
    var pickedIn: Uri? = null

    /** Files left outside because Android hides their location from Hida, until the user has answered. */
    var locationHidden by mutableStateOf<LocationHidden?>(null)

    /** Window bounds of the tiles on screen, for the viewer's open and close motion. */
    val tileBounds = HashMap<String, Rect>()

    private val grids = HashMap<String, LazyGridState>()
    fun grid(tab: GalleryTab, folderId: String?): LazyGridState =
        grids.getOrPut("${tab.name}/${folderId.orEmpty()}") { LazyGridState() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Work that must outlive the gallery screen (a long import keeps going under Settings). */
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    /** The import or move-out in progress, for the progress pill. */
    var job by mutableStateOf<LongJob?>(null)

    /** A file the grid should scroll to once it is on the list (the first of an import). */
    var scrollTo by mutableStateOf<String?>(null)

    /**
     * Takes [paths] off the screen now and deletes them once the Undo window has passed. A
     * delete already waiting is carried out first. The files go even if the vault locks in the
     * meantime; only killing the app inside the window leaves them in place.
     */
    fun deleteLater(app: AppState, paths: Set<String>, windowMs: Long = app.timeToAct(UNDO_WINDOW_MS, UNDO_WINDOW_MOST_MS)) {
        if (paths.isEmpty()) return
        commitPendingDelete(app)
        hidden = hidden + paths
        app.vault.markLeaving(paths, true)
        val job = scope.launch {
            delay(windowMs)
            carryOut(app, paths)
        }
        pendingDelete = PendingDelete(paths, job) { app.vault.markLeaving(paths, false) }
    }

    fun undoDelete() {
        val pending = pendingDelete ?: return
        pending.job.cancel()
        pending.onUndo()
        hidden = hidden - pending.paths
        pendingDelete = null
    }

    /** Ends the Undo window at once (another delete, or the bar was dismissed). */
    fun commitPendingDelete(app: AppState) {
        val pending = pendingDelete ?: return
        pending.job.cancel()
        pendingDelete = null
        scope.launch { carryOut(app, pending.paths) }
    }

    private suspend fun carryOut(app: AppState, paths: Set<String>) {
        withContext(NonCancellable) {
            runCatching { app.vault.deleteMedia(paths.toList()) }
            app.vault.markLeaving(paths, false)
            if (pendingDelete?.paths === paths) pendingDelete = null
            app.dropMedia(paths)
            hidden = hidden - paths
            paths.forEach { resume.remove(it) }
        }
    }

    companion object {
        const val UNDO_WINDOW_MS = 5000L

        /** The longest the accessibility settings can stretch it: deleted files should not linger. */
        const val UNDO_WINDOW_MOST_MS = 30_000L
        const val MIN_COLUMNS = 2
        const val MAX_COLUMNS = 6
    }
}

// ───────────────────────── What a grid shows ─────────────────────────

class FolderCard(val folder: VaultFolder, val count: Int, val cover: MediaFile?)

sealed interface GridEntry {
    val key: String
}

/** A small label over a block ("Folders", "Files"). */
class TitleEntry(val text: String) : GridEntry {
    override val key = "title-$text"
}

/** One row of folder cards, as many as fit the width. */
class FolderRowEntry(val cards: List<FolderCard>, val perRow: Int) : GridEntry {
    override val key = "folders-${cards.first().folder.id}"
}

/** The date over a day's files, with the files it stands for (for "select the day"). */
class DayEntry(val label: String, val paths: List<String>) : GridEntry {
    override val key = "day-$label"
}

class FileEntry(val file: MediaFile) : GridEntry {
    override val key get() = file.path
}

private val DAY_THIS_YEAR = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())
private val DAY_OTHER_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

/**
 * The rows of one grid: the folders of the place (if any), then its files in [sort] order, under
 * day headings when they are sorted by date and [byDay] is set. Without [titles] nothing stands
 * over the blocks: in a low window that room is the files'.
 */
fun buildEntries(
    files: List<MediaFile>,
    cards: List<FolderCard>,
    sort: SortOrder,
    byDay: Boolean,
    foldersPerRow: Int,
    titles: Boolean = true,
    today: LocalDate = LocalDate.now(),
): List<GridEntry> {
    val out = ArrayList<GridEntry>(files.size + cards.size + 16)
    if (cards.isNotEmpty()) {
        if (titles) out += TitleEntry("Folders")
        cards.chunked(foldersPerRow.coerceAtLeast(1)).mapTo(out) { FolderRowEntry(it, foldersPerRow) }
    }
    val sorted = sort.sort(files)
    if (byDay && sort.byDate) {
        val zone = ZoneId.systemDefault()
        var day: LocalDate? = null
        var bucket = ArrayList<MediaFile>()
        fun flush() {
            val d = day ?: return
            val label = when {
                d == today -> "Today"
                d == today.minusDays(1) -> "Yesterday"
                d.year == today.year -> d.format(DAY_THIS_YEAR)
                else -> d.format(DAY_OTHER_YEAR)
            }
            out += DayEntry(label, bucket.map { it.path })
            bucket.mapTo(out) { FileEntry(it) }
            bucket = ArrayList()
        }
        for (file in sorted) {
            val d = Instant.ofEpochMilli(file.lastModified).atZone(zone).toLocalDate()
            if (d != day) {
                flush()
                day = d
            }
            bucket += file
        }
        flush()
    } else {
        if (titles && cards.isNotEmpty() && sorted.isNotEmpty()) out += TitleEntry("Files")
        sorted.mapTo(out) { FileEntry(it) }
    }
    return out
}

/** "3 items", "1 item". */
fun countLabel(n: Int, one: String = "item", many: String = "items"): String = "$n ${if (n == 1) one else many}"
