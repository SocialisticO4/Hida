package app.hida.vault.ui.screens.gallery

import app.hida.vault.ui.components.lift
import app.hida.vault.ui.theme.segmentContainerColor
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.clearAndSetSemantics
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hida.vault.core.LocationHiddenException
import app.hida.vault.core.MediaFile
import app.hida.vault.core.MovedIn
import app.hida.vault.core.VaultFolder
import app.hida.vault.ui.components.Choice
import app.hida.vault.ui.components.scrollEdge
import app.hida.vault.ui.components.ConfirmDialog
import app.hida.vault.ui.components.FloatingNavBar
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.GlassToolbar
import app.hida.vault.ui.components.PullHeader
import app.hida.vault.ui.components.ToolbarItem
import app.hida.vault.ui.components.rememberPullHeader
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.NavItem
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.LocalWave
import app.hida.vault.ui.components.behindGlass
import app.hida.vault.ui.components.wavy
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.navBarSpace
import app.hida.vault.ui.components.rememberGlassBackdrop
import app.hida.vault.ui.components.sectionSwipe
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.nav.Route
import app.hida.vault.ui.nav.inVault
import app.hida.vault.ui.screens.viewer.PhotoViewer
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the gallery is asking the user, one thing at a time. */
private sealed interface Ask {
    /** A new folder; [thenMove] are files to put into it straight away. */
    class NewFolder(val thenMove: Set<String> = emptySet()) : Ask
    class RenameFolder(val folder: VaultFolder) : Ask
    class DeleteFolder(val folder: VaultFolder) : Ask
    class FolderOptions(val folder: VaultFolder) : Ask
    class RenameFile(val file: MediaFile) : Ask
    /** Which app to choose photos and videos in. */
    class PickFrom(val apps: List<GalleryApp>) : Ask
    data object MoveTo : Ask
    data object MoveOut : Ask
    data object Sort : Ask
}

private val NavItems = GalleryTab.entries.map { NavItem(it.title, it.icon) } +
    NavItem("Settings", HidaIcons.NavSettings)

/**
 * The vault's three sections, each with its folders and files: grid or list, search, sorting,
 * selection, the add button, and the photo viewer drawn over it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GalleryScreen() {
    val app = LocalApp.current
    val ui = app.gallery
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    var selection by remember { mutableStateOf(emptySet<String>()) }
    var selecting by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var fabOpen by remember { mutableStateOf(false) }

    // Every visit reloads: the first is the initial load, later ones pick up what a viewer changed.
    LaunchedEffect(Unit) { app.refreshLibrary() }

    val tab = ui.tab
    val list = ui.isList(tab)
    val sort = ui.sortOf(tab)
    val known = remember(ui.folders) { ui.folders.mapTo(HashSet()) { it.id } }
    // A folder that no longer exists (deleted) leaves its place and its files at the root.
    val folderId = ui.folderId?.takeIf { it in known }
    val folder = remember(ui.folders, folderId) { ui.folders.firstOrNull { it.id == folderId } }
    val searchText = ui.query.trim()
    val searchingNow = ui.searching && searchText.isNotEmpty()

    val ofTab = remember(app.media, ui.hidden, tab) { app.media.filter { it.tab == tab && it.path !in ui.hidden } }
    val allCards = remember(ofTab, ui.folders, tab, known) {
        val byFolder = ofTab.groupBy { it.folderId?.takeIf { id -> id in known } }
        ui.folders.filter { it.section == tab.section }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { f ->
                val inside = byFolder[f.id].orEmpty()
                FolderCard(f, inside.size, inside.maxByOrNull { it.lastModified }?.takeIf { tab == GalleryTab.Photos })
            }
    }
    val files = remember(ofTab, folderId, searchingNow, searchText, known) {
        if (searchingNow) ofTab.filter { it.displayName.contains(searchText, ignoreCase = true) }
        else ofTab.filter { it.folderId?.takeIf { id -> id in known } == folderId }
    }
    val cards = remember(allCards, folderId, searchingNow, searchText) {
        when {
            searchingNow -> allCards.filter { it.folder.name.contains(searchText, ignoreCase = true) }
            folderId == null -> allCards
            else -> emptyList()
        }
    }
    val wide = configuration.screenWidthDp.toFloat() / configuration.smallestScreenWidthDp.coerceAtLeast(1)
    val columns = (ui.columns * wide).roundToInt().coerceAtLeast(GalleryUiState.MIN_COLUMNS)
    // The list has one folder to a row, as a row of the group; the grid as many cards as fit.
    val foldersPerRow = if (list) 1 else (configuration.screenWidthDp / 184).coerceIn(2, 5)
    // On a phone on its side the folders are low cards without a title, or no picture would fit under them.
    val low = !list && configuration.screenHeightDp < 480
    val entries = remember(files, cards, sort, list, tab, foldersPerRow, low) {
        buildEntries(files, cards, sort, byDay = tab == GalleryTab.Photos, foldersPerRow = foldersPerRow, titles = !low)
    }
    val ordered = remember(entries) { entries.mapNotNull { (it as? FileEntry)?.file } }
    val grid = ui.grid(tab, folderId)

    // The add button steps aside while the grid scrolls down through the pictures, so it never
    // rests on a tile for long, and comes back on the way up, at the end, and in another place.
    var addTucked by remember { mutableStateOf(false) }
    val tuckOnScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y < -1f) addTucked = true else if (consumed.y > 1f) addTucked = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(tab, folderId) { addTucked = false }
    LaunchedEffect(grid) { snapshotFlow { grid.canScrollForward }.collect { if (!it) addTucked = false } }
    val rootLabel = tab.title

    fun clearSelection() {
        selection = emptySet()
        selecting = false
    }

    // Search is typed on Hida's own keyboard, so no keyboard app sees what is looked for in the vault.
    var typing by remember { mutableStateOf(false) }
    var keyboardHeight by remember { mutableStateOf(0.dp) }
    val keyboardShown = ui.searching && typing
    val density = LocalDensity.current

    fun closeSearch() {
        ui.searching = false
        ui.query = ""
        typing = false
    }

    /** Opens another of the bottom bar's places, from the bar or by a swipe. True if it is a section of this page. */
    fun openSection(index: Int): Boolean {
        fabOpen = false
        val section = GalleryTab.entries.getOrNull(index)
        if (section == null) {
            app.push(Route.Settings)
        } else {
            closeSearch()
            ui.tab = section
        }
        return section != null
    }

    // Leaving for Settings or the lock screen ends a search; a viewer opened from the results keeps it.
    DisposableEffect(ui) {
        onDispose {
            val next = app.route
            if (next is Route.Settings || !next.inVault) {
                ui.searching = false
                ui.query = ""
            }
        }
    }

    fun open(file: MediaFile) {
        haptics.press()
        when {
            file.isAudio -> {
                ui.queue = ordered.filter { it.isAudio }.map { it.path }
                app.push(Route.Audio(file.path))
            }
            file.isDocument -> app.push(Route.Document(file.path))
            file.isVideo -> {
                ui.queue = ordered.filter { it.isVideo }.map { it.path }
                app.push(Route.Video(file.path))
            }
            else -> {
                val shown = ordered.filter { it.isImage || it.isVideo }
                ui.viewer = ViewerRequest(shown, shown.indexOfFirst { it.path == file.path }.coerceAtLeast(0))
            }
        }
    }

    fun importAll(uris: List<Uri>) {
        app.pickerOpen = false
        app.touch()
        if (uris.isEmpty()) return
        app.importInto(uris, tab, folderId)
    }

    // The system's file picker lets Hida delete the one file that was picked, which makes this a move
    // without a storage permission or a prompt. A gallery app only lets Hida read, so Android asks the
    // user about the move. Android's photo picker gives read-only copies, without their names.
    val pickFiles = remember { PickFiles() }
    val filePicker = rememberLauncherForActivityResult(pickFiles) { uris ->
        uris.lastOrNull()?.let(::folderOf)?.let { ui.pickedIn = it }
        importAll(uris)
    }
    var toMove by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val movePermission = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { answer ->
        val uris = toMove
        toMove = emptyList()
        if (answer.resultCode != Activity.RESULT_OK) app.toaster.show("Nothing was moved")
        importAll(if (answer.resultCode == Activity.RESULT_OK) uris else emptyList())
    }
    val galleryPicker = rememberLauncherForActivityResult(PickInGallery()) { uris ->
        val items = uris.map { app.vault.phoneItem(it) ?: it }.distinct()
        val onPhone = items.filter { app.vault.phoneItem(it) != null }
        if (onPhone.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            importAll(items)
        } else {
            app.touch()
            toMove = items
            movePermission.launch(IntentSenderRequest.Builder(moveRequest(context, onPhone)).build())
        }
    }
    MoveOutFolderPicker()
    LocationPermission()

    fun pick(vararg types: String) {
        fabOpen = false
        pickFiles.start = ui.pickedIn
        app.openPicker(filePicker, arrayOf(*types))
    }

    fun pickPhotos() {
        fabOpen = false
        scope.launch {
            val apps = withContext(Dispatchers.IO) { runCatching { galleryApps(context) }.getOrDefault(emptyList()) }
            if (apps.isEmpty()) pick("image/*", "video/*") else ask = Ask.PickFrom(apps)
        }
    }

    fun deleteSelected() {
        val paths = selection
        clearSelection()
        ui.deleteLater(app, paths)
    }

    fun moveSelectedTo(target: String?) {
        val paths = selection.toList()
        clearSelection()
        scope.launch {
            val ok = runCatching { app.vault.moveToFolder(paths, target) }.isSuccess
            if (ok) haptics.confirm() else haptics.error()
            val name = ui.folders.firstOrNull { it.id == target }?.name ?: rootLabel
            app.toaster.show(if (ok) "Moved ${countLabel(paths.size)} to $name" else "Couldn’t move ${if (paths.size == 1) "it" else "them"}. Try again.")
            app.refreshLibrary()
        }
    }

    // Back undoes one thing at a time before it leaves the app. Keyed on the app-wide back handler
    // so this one is registered again after it whenever that one changes, and is asked first.
    key(app.canGoBack) {
        BackHandler(enabled = fabOpen || selecting || ui.searching || folderId != null) {
            when {
                fabOpen -> fabOpen = false
                selecting -> clearSelection()
                ui.searching -> closeSearch()
                else -> ui.openFolder(null)
            }
        }
    }

    // The first of a batch that has just arrived comes into view.
    LaunchedEffect(ui.scrollTo, entries) {
        val target = ui.scrollTo ?: return@LaunchedEffect
        val index = entries.indexOfFirst { it.key == target }
        if (index >= 0) {
            ui.scrollTo = null
            if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.animateScrollToItem(index)
        }
    }
    LaunchedEffect(ui.marked) {
        if (ui.marked.isNotEmpty()) {
            delay(2600)
            ui.marked = emptySet()
        }
    }
    // A selection never outlives the files it names.
    LaunchedEffect(ordered) {
        if (selection.isNotEmpty()) {
            val present = ordered.mapTo(HashSet()) { it.path }
            selection = selection.filterTo(HashSet()) { it in present }
        }
    }

    val header = rememberPullHeader(tab to folderId)
    val barSpace = navBarSpace()
    val motion = MaterialTheme.motionScheme
    // What the glass bar looks at: the page, which lies beside the bar and never around it.
    val backdrop = rememberGlassBackdrop()
    val wave = LocalWave.current
    Box(Modifier.fillMaxSize().nestedScroll(tuckOnScroll).background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().nestedScroll(header.connection).behindGlass(backdrop).wavy().background(MaterialTheme.colorScheme.background)) {
            val pageColour = MaterialTheme.colorScheme.background
            AnimatedContent(
                ui.searching && !selecting,
                // Over the list, which passes under the bar into a soft edge instead of being cut off.
                modifier = Modifier.zIndex(1f).scrollEdge(pageColour) { depth ->
                    if (grid.firstVisibleItemIndex > 0) 1f else (grid.firstVisibleItemScrollOffset / depth).coerceIn(0f, 1f)
                },
                transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                label = "top bar",
            ) { search ->
                when {
                    search -> SearchBar(
                        query = ui.query,
                        placeholder = tab.searchHint,
                        typing = typing,
                        onType = { typing = true },
                        onClear = {
                            ui.query = ""
                            typing = true
                        },
                        onClose = ::closeSearch,
                    )
                    // A section goes without its name, which the bottom bar shows already; a folder has its own. Choosing
                    // files keeps the header as tall as it is, so the file under the finger stays there.
                    else -> PullHeader(
                        title = when {
                            selecting -> if (selection.isEmpty()) "Select" else "${selection.size} selected"
                            else -> folder?.name ?: tab.title
                        },
                        state = header,
                        named = selecting || folder != null,
                        subject = Triple(selecting, tab, folderId),
                        onBack = when {
                            selecting -> ::clearSelection
                            folder != null -> ({ ui.openFolder(null) })
                            else -> null
                        },
                        backIcon = if (selecting) HidaIcons.Close else HidaIcons.ArrowBack,
                        backLabel = if (selecting) "Stop selecting" else "Back to ${tab.title}",
                    ) {
                        if (selecting) {
                            val all = ordered.isNotEmpty() && selection.size == ordered.size
                            IconAction(
                                if (all) HidaIcons.Deselect else HidaIcons.SelectAll,
                                if (all) "Select none" else "Select all",
                                { selection = if (all) emptySet() else ordered.mapTo(HashSet()) { it.path } },
                                enabled = ordered.isNotEmpty(),
                            )
                            return@PullHeader
                        }
                        IconAction(HidaIcons.Search, "Search", {
                            wave?.start()
                            ui.searching = true
                            typing = true
                        })
                        IconAction(HidaIcons.LockOutlined, "Lock the vault", app::lock, heavy = true)
                        Box {
                            IconAction(HidaIcons.MoreVert, "More options", { menuOpen = true })
                            val view: @Composable ColumnScope.() -> Unit = {
                                MenuRow(MediaIcons.Checklist, "Select", {
                                    menuOpen = false
                                    selecting = true
                                }, enabled = ordered.isNotEmpty())
                                MenuRow(MediaIcons.Sort, "Sort by", {
                                    menuOpen = false
                                    ask = Ask.Sort
                                })
                                if (tab != GalleryTab.Photos) {
                                    MenuRow(
                                        if (list) HidaIcons.GridView else HidaIcons.ViewList,
                                        if (list) "Show as grid" else "Show as list",
                                        {
                                            menuOpen = false
                                            ui.setList(tab, !list)
                                        },
                                    )
                                }
                            }
                            // The open folder's own actions sit apart, Delete last.
                            val folderActions: @Composable ColumnScope.() -> Unit = {
                                if (folder != null) {
                                    MenuRow(MediaIcons.DriveFileRenameOutline, "Rename folder", {
                                        menuOpen = false
                                        ask = Ask.RenameFolder(folder)
                                    })
                                    MenuRow(HidaIcons.DeleteOutlined, "Delete folder", {
                                        menuOpen = false
                                        ask = Ask.DeleteFolder(folder)
                                    }, destructive = true)
                                }
                            }
                            OverflowMenu(menuOpen, { menuOpen = false }, if (folder != null && !app.decoy) listOf(view, folderActions) else listOf(view))
                        }
                    }
                }
            }

            val place = tab.name + "/" + folderId.orEmpty()
            AnimatedContent(
                place,
                modifier = Modifier.weight(1f).fillMaxWidth().sectionSwipe(
                    // While choosing files or searching, a slip of the finger must not lose what was chosen or found.
                    enabled = !selecting && !ui.searching && ui.viewer == null,
                    previous = tab.ordinal > 0,
                    next = tab.ordinal < NavItems.lastIndex,
                    onSwipe = { openSection(tab.ordinal + it) },
                ),
                transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
                label = "place",
            ) { shown ->
                when {
                    // Both at once: folders that came after the files would land above them, out of sight.
                    !app.mediaLoaded || !ui.foldersLoaded -> Loading(Modifier.fillMaxSize())
                    // The place on its way out: the list already belongs to the new one.
                    shown != place -> Box(Modifier.fillMaxSize())
                    entries.isEmpty() -> StatePanel(
                        icon = when {
                            searchingNow -> HidaIcons.Search
                            folder != null -> HidaIcons.Folder
                            else -> tab.icon
                        },
                        title = when {
                            searchingNow -> "Nothing found"
                            folder != null -> "This folder is empty"
                            else -> tab.emptyTitle
                        },
                        // The decoy shows the same empty vault a new one does, without pointing
                        // at an add button it does not have.
                        body = when {
                            searchingNow -> "No name here matches “$searchText”."
                            app.decoy -> null
                            folder != null -> "Tap + to move files in from your phone, or bring some from ${tab.title}."
                            else -> tab.emptyBody
                        },
                        // Above Hida's keyboard while it is up, so the answer is never hidden under it.
                        modifier = Modifier.padding(bottom = if (keyboardShown) keyboardHeight else barSpace),
                    )
                    else -> MediaGrid(
                        entries = entries,
                        state = grid,
                        columns = columns,
                        low = low,
                        list = list,
                        selection = selection,
                        selecting = selecting,
                        marked = ui.marked,
                        tileBounds = ui.tileBounds,
                        bottomSpace = if (keyboardShown) keyboardHeight + 16.dp else barSpace + 96.dp,
                        onOpen = ::open,
                        onToggle = { file ->
                            haptics.select()
                            selection = if (file.path in selection) selection - file.path else selection + file.path
                        },
                        onSelect = {
                            selecting = true
                            selection = it
                        },
                        onToggleDay = { day ->
                            haptics.select()
                            selection = if (day.paths.all { it in selection }) selection - day.paths.toSet() else selection + day.paths
                        },
                        onOpenFolder = {
                            closeSearch()
                            ui.openFolder(it.id)
                        },
                        onFolderMenu = { if (!app.decoy) ask = Ask.FolderOptions(it) },
                        onPinch = { delta ->
                            val next = (ui.columns + delta).coerceIn(GalleryUiState.MIN_COLUMNS, GalleryUiState.MAX_COLUMNS)
                            if (next != ui.columns) {
                                haptics.select()
                                ui.columns = next
                            }
                        },
                    )
                }
            }
        }

        // A tap outside the open add menu closes it.
        if (fabOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    // TalkBack closes the menu with its own button, not with an unnamed page.
                    .clearAndSetSemantics { }
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close menu") { fabOpen = false },
            )
        }

        val job = ui.job
        val pending = ui.pendingDelete
        // The add button keeps clear of the messages that come up beside it.
        val lift by animateDpAsState(
            (if (pending != null) UndoBarSpace else 0.dp) + app.toaster.lift(corner = 80.dp),
            motion.defaultSpatialSpec(), label = "lift",
        )

        // The bottom bar: sections, or the actions on what is selected.
        AnimatedContent(
            selecting,
            modifier = Modifier.align(Alignment.BottomCenter),
            transitionSpec = {
                // The two are one bar that holds something else: it stays where it is, and the new one is there before the
                // old one goes, so the glass never thins out in between.
                fadeIn(tween(160)) togetherWith fadeOut(tween(140, delayMillis = 100))
            },
            label = "bottom bar",
        ) { choosing ->
            if (choosing) {
                val some = selection.isNotEmpty() && job == null
                GlassToolbar(
                    listOf(
                        ToolbarItem("Move", HidaIcons.BarMove, enabled = some && !app.decoy) { ask = Ask.MoveTo },
                        ToolbarItem("Move out", HidaIcons.BarMoveOut, enabled = some) { ask = Ask.MoveOut },
                        ToolbarItem("Rename", HidaIcons.BarRename, enabled = selection.size == 1 && job == null) {
                            ordered.firstOrNull { it.path in selection }?.let { ask = Ask.RenameFile(it) }
                        },
                        ToolbarItem("Delete", HidaIcons.BarDelete, enabled = some, heavy = true, onClick = ::deleteSelected),
                    ),
                    backdrop = backdrop,
                    frosted = tab != GalleryTab.Photos,
                )
            } else if (!keyboardShown) {
                FloatingNavBar(
                    items = NavItems,
                    current = tab.ordinal,
                    backdrop = backdrop,
                    frosted = tab != GalleryTab.Photos,
                    onSelect = { index ->
                        if (index == tab.ordinal) {
                            // The open section again: back to its top.
                            fabOpen = false
                            closeSearch()
                            ui.openFolder(null)
                            scope.launch { ui.grid(tab, null).animateScrollToItem(0) }
                        } else {
                            openSection(index)
                        }
                    },
                )
            }
        }

        if (pending != null) {
            UndoBar(
                "Deleted ${countLabel(pending.paths.size)}",
                onUndo = { ui.undoDelete() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, bottom = barSpace + 12.dp),
            )
        }

        // The add button, or the job it started. The decoy has neither.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal))
                .padding(bottom = barSpace + lift),
        ) {
            when {
                job != null -> ProgressPill(
                    "${job.verb} ${(job.done + 1).coerceAtMost(job.total)} of ${job.total}",
                    fraction = job.done.toFloat() / job.total.coerceAtLeast(1),
                    onCancel = { job.cancelled = true },
                    modifier = Modifier.padding(end = 16.dp, bottom = 16.dp),
                )
                else -> AnimatedVisibility(
                    visible = !app.decoy && !selecting && !ui.searching && app.mediaLoaded && (!addTucked || fabOpen),
                    enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f)),
                    exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.95f, transformOrigin = TransformOrigin(1f, 1f)),
                ) {
                    AddMenu(
                        expanded = fabOpen,
                        onExpanded = {
                            haptics.press()
                            if (it) wave?.start()
                            fabOpen = it
                        },
                        tab = tab,
                        inFolder = folder != null,
                        onPhotos = ::pickPhotos,
                        onAudio = { pick("audio/*", "application/ogg") },
                        onFiles = { pick("*/*") },
                        onNewFolder = {
                            fabOpen = false
                            ask = Ask.NewFolder()
                        },
                    )
                }
            }
        }

        // Hida's own keyboard for the search, over the bottom bar.
        AnimatedVisibility(
            visible = keyboardShown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
            exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { it / 2 },
        ) {
            SecretKeyboard(
                onKey = { c -> if (ui.query.length < 80) ui.query += c },
                onDelete = { ui.query = dropLastCharacter(ui.query) },
                onEnter = { typing = false },
                enterLabel = "Search",
                enterIcon = HidaIcons.Search,
                onHide = { typing = false },
                modifier = Modifier
                    .onSizeChanged { keyboardHeight = with(density) { it.height.toDp() } }
                    .background(MaterialTheme.colorScheme.background),
            )
        }

        ui.viewer?.let { request ->
            PhotoViewer(
                request = request,
                onPage = { file ->
                    // Keeps the tile of the picture on show inside the grid, so closing lands on it.
                    val index = entries.indexOfFirst { it.key == file.path }
                    if (index >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                        scope.launch { grid.scrollToItem((index - columns).coerceAtLeast(0)) }
                    }
                },
                onClosed = {
                    ui.viewer = null
                    ui.immersive = false
                },
            )
        }
    }

    // ───────── Questions ─────────

    fun nameProblem(name: String, except: String? = null): String? =
        if (ui.folders.any { it.section == tab.section && it.id != except && it.name.equals(name, ignoreCase = true) }) {
            "A folder with this name already exists"
        } else null

    when (val asked = ask) {
        null -> Unit
        is Ask.NewFolder -> NameDialog(
            title = "New folder",
            initial = "",
            confirmLabel = "Create",
            problem = { nameProblem(it) },
            onDismiss = { ask = null },
            onConfirm = { name ->
                ask = null
                val toMove = asked.thenMove
                if (toMove.isNotEmpty()) clearSelection()
                scope.launch {
                    val created = runCatching { app.vault.createFolder(name, tab.section) }.getOrNull()
                    if (created != null && toMove.isNotEmpty()) runCatching { app.vault.moveToFolder(toMove.toList(), created.id) }
                    if (created != null) haptics.confirm() else haptics.error()
                    app.toaster.show(
                        when {
                            created == null -> "Couldn’t create the folder. Try again."
                            toMove.isNotEmpty() -> "Moved ${countLabel(toMove.size)} to $name"
                            else -> "Folder created"
                        }
                    )
                    app.refreshLibrary()
                    // Folders lead the page: bring the new one into view.
                    if (created != null && folderId == null) runCatching { grid.animateScrollToItem(0) }
                }
            },
        )
        is Ask.RenameFolder -> NameDialog(
            title = "Rename folder",
            initial = asked.folder.name,
            confirmLabel = "Rename",
            problem = { nameProblem(it, except = asked.folder.id) },
            onDismiss = { ask = null },
            onConfirm = { name ->
                ask = null
                scope.launch {
                    val ok = runCatching { app.vault.renameFolder(asked.folder.id, name) }.isSuccess
                    if (ok) haptics.confirm() else haptics.error()
                    if (!ok) app.toaster.show("Couldn’t rename the folder. Try again.")
                    app.refreshLibrary()
                }
            },
        )
        is Ask.FolderOptions -> HidaSheet({ ask = null }, asked.folder.name) {
            SheetGroup {
                SheetRow(MediaIcons.FolderOpen, "Open", {
                    ask = null
                    closeSearch()
                    ui.openFolder(asked.folder.id)
                })
                SheetRow(MediaIcons.DriveFileRenameOutline, "Rename", { ask = Ask.RenameFolder(asked.folder) })
            }
            SheetGroup(Modifier.padding(top = 16.dp)) {
                SheetRow(HidaIcons.DeleteOutlined, "Delete", { ask = Ask.DeleteFolder(asked.folder) }, destructive = true)
            }
        }
        is Ask.DeleteFolder -> {
            val inside = remember(asked, ofTab) { ofTab.filter { it.folderId == asked.folder.id }.map { it.path } }
            fun remove(filesToo: Boolean) {
                ask = null
                if (ui.folderIdOf(tab) == asked.folder.id) ui.openFolder(null)
                scope.launch {
                    // The files leave the folder first, so Undo brings them back at the root.
                    val ok = runCatching { app.vault.deleteFolder(asked.folder.id) }.isSuccess
                    if (ok) haptics.confirm() else haptics.error()
                    if (ok && filesToo && inside.isNotEmpty()) ui.deleteLater(app, inside.toSet())
                    else app.toaster.show(if (ok) "Folder deleted" else "Couldn’t delete the folder. Try again.")
                    app.refreshLibrary()
                }
            }
            DeleteFolderDialog(
                asked.folder, inside.size, rootLabel,
                onKeepFiles = { remove(filesToo = false) },
                onDeleteFiles = { remove(filesToo = true) },
                onDismiss = { ask = null },
            )
        }
        is Ask.RenameFile -> NameDialog(
            title = "Rename file",
            initial = asked.file.displayName,
            confirmLabel = "Rename",
            keepExtension = true,
            onDismiss = { ask = null },
            onConfirm = { name ->
                ask = null
                clearSelection()
                scope.launch {
                    val ok = runCatching { app.vault.renameMedia(asked.file.path, name) }.getOrDefault(false)
                    if (ok) haptics.confirm() else haptics.error()
                    if (!ok) app.toaster.show("Couldn’t rename “${asked.file.displayName}”. Try again.")
                    app.refreshLibrary()
                }
            },
        )
        is Ask.PickFrom -> PickFromSheet(
            apps = asked.apps,
            onApp = {
                ask = null
                app.openPicker(galleryPicker, it.component)
            },
            onFiles = {
                ask = null
                pick("image/*", "video/*")
            },
            onDismiss = { ask = null },
        )
        Ask.MoveTo -> {
            val inFolders = remember(selection, ordered) { ordered.any { it.path in selection && it.folderId in known } }
            FolderPickerSheet(
                title = "Move ${countLabel(selection.size)} to",
                folders = allCards,
                current = folderId.takeIf { !searchingNow },
                rootLabel = rootLabel,
                showRoot = inFolders,
                onPick = {
                    ask = null
                    moveSelectedTo(it)
                },
                onNewFolder = { ask = Ask.NewFolder(thenMove = selection) },
                onDismiss = { ask = null },
            )
        }
        Ask.MoveOut -> ConfirmDialog(
            icon = MediaIcons.Output,
            title = moveOutTitle(ofTab.filter { it.path in selection }),
            body = moveOutBody(selection.size, app.vault.exportNeedsFolder),
            confirmLabel = "Move out",
            destructive = false,
            onDismiss = { ask = null },
            onConfirm = {
                ask = null
                val paths = selection.toList()
                clearSelection()
                app.moveOut(paths)
            },
        )
        Ask.Sort -> ChoiceSheet(
            title = "Sort by",
            options = SortOrder.entries.map { Choice(it, it.label) },
            selected = sort,
            onPick = {
                ask = null
                ui.setSort(tab, it)
                scope.launch { grid.scrollToItem(0) }
            },
            onDismiss = { ask = null },
        )
    }
}

// ───────────────────────── Top bar search ─────────────────────────

/**
 * The top bar while searching: what has been typed on Hida's keyboard, with a caret while it is
 * up. Tapping the line brings the keyboard back; there is no text field, so no keyboard app,
 * clipboard or autofill service sees the search.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    query: String,
    placeholder: String,
    typing: Boolean,
    onType: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    TopAppBar(
        navigationIcon = { IconAction(HidaIcons.ArrowBack, "Close search", onClose) },
        title = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    // Material's search bar: a full capsule one tone above the page.
                    .clip(CircleShape)
                    .background(segmentContainerColor)
                    .clickable(onClickLabel = "Type", onClick = onType)
                    .padding(horizontal = 16.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = if (query.isEmpty()) placeholder else "$placeholder: $query"
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (query.isNotEmpty()) {
                    Text(
                        query,
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Caret(active = typing)
                if (query.isEmpty()) {
                    Text(
                        placeholder, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp),
                    )
                }
            }
        },
        actions = { if (query.isNotEmpty()) IconAction(HidaIcons.Close, "Clear search", onClear) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background, scrolledContainerColor = scheme.background),
    )
}

// ───────────────────────── Add button ─────────────────────────

/** The one add button. It opens a short menu that follows the section and folder on show. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddMenu(
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    tab: GalleryTab,
    inFolder: Boolean,
    onPhotos: () -> Unit,
    onAudio: () -> Unit,
    onFiles: () -> Unit,
    onNewFolder: () -> Unit,
) {
    FloatingActionButtonMenu(
        expanded = expanded,
        button = {
            ToggleFloatingActionButton(
                checked = expanded,
                onCheckedChange = onExpanded,
                modifier = Modifier.semantics {
                    contentDescription = "Add"
                    stateDescription = if (expanded) "Menu open" else "Menu closed"
                },
            ) {
                val icon by remember { derivedStateOf { if (checkedProgress > 0.5f) HidaIcons.Close else HidaIcons.Add } }
                Icon(icon, null, Modifier.animateIcon({ checkedProgress }))
            }
        },
    ) {
        if (tab == GalleryTab.Photos) {
            FloatingActionButtonMenuItem(onClick = onPhotos, text = { Text("Add photos and videos") }, icon = { Icon(MediaIcons.AddPhotoAlternate, null) })
        }
        if (tab == GalleryTab.Audio) {
            FloatingActionButtonMenuItem(onClick = onAudio, text = { Text("Add audio") }, icon = { Icon(MediaIcons.Audiotrack, null) })
        }
        FloatingActionButtonMenuItem(onClick = onFiles, text = { Text("Add files") }, icon = { Icon(MediaIcons.UploadFile, null) })
        if (!inFolder) {
            FloatingActionButtonMenuItem(onClick = onNewFolder, text = { Text("New folder") }, icon = { Icon(MediaIcons.CreateNewFolder, null) })
        }
    }
}

/** Opens [picker] and holds the auto-lock meanwhile. False, and says so, when no app on the phone can do it. */
private fun <I> AppState.openPicker(picker: ActivityResultLauncher<I>, input: I): Boolean = try {
    pickerOpen = true
    picker.launch(input)
    true
} catch (_: ActivityNotFoundException) {
    pickerOpen = false
    toaster.show("This phone has no app for choosing files")
    false
}

// ───────────────────────── Library jobs ─────────────────────────

/** Reloads the files and the folders. In the decoy both stay empty and nothing is read. */
internal suspend fun AppState.refreshLibrary() {
    reloadMedia()
    if (!decoy) runCatching { vault.listFolders() }.onSuccess { gallery.folders = it }
    gallery.foldersLoaded = true
}

/**
 * Moves the picked files into the vault, one after another, counting as it goes. Files of the
 * section on show land in the open folder; the others go to their own section. It keeps going
 * when the gallery leaves the screen and stops when the vault locks.
 */
internal fun AppState.importInto(uris: List<Uri>, tab: GalleryTab, folderId: String?, askedForLocation: Boolean = false) {
    val ui = gallery
    if (ui.job != null) {
        toaster.show("Wait for the current job to finish")
        return
    }
    val job = LongJob("Moving in", uris.size)
    ui.job = job
    ui.launch {
        val moved = ArrayList<MovedIn>()
        val hidden = ArrayList<Uri>()
        var fromDownloads = 0
        for (uri in uris) {
            if (job.cancelled || !vault.isVaultUnlocked()) break
            runCatching { vault.moveIn(uri).getOrThrow() }
                .onSuccess { moved += it }
                .onFailure {
                    if (it is LocationHiddenException) if (it.fromDownloads) fromDownloads++ else hidden += uri
                }
            job.done++
            touch()
        }
        val here = moved.filter { it.file.tab == tab }
        // A file that was already in the vault keeps the folder it was sorted into.
        val toFile = here.filter { it.file.folderId == null }.map { it.file.path }.distinct()
        if (folderId != null && toFile.isNotEmpty()) runCatching { vault.moveToFolder(toFile, folderId) }
        ui.job = null
        if (!vault.isVaultUnlocked()) return@launch
        refreshLibrary()
        if (hidden.isNotEmpty() && !askedForLocation) {
            // LocationPermission asks about these; the message is about the others, if any.
            ui.locationHidden = LocationHidden(hidden, tab, folderId)
            if (hidden.size < uris.size) toaster.show(moveInMessage(moved, uris.size - hidden.size, tab, job.cancelled, fromDownloads, fromDownloads))
        } else {
            toaster.show(moveInMessage(moved, uris.size, tab, job.cancelled, hidden.size + fromDownloads, fromDownloads))
        }
        if (here.isNotEmpty()) {
            ui.marked = here.mapTo(HashSet()) { it.file.path }
            ui.scrollTo = ui.sortOf(tab).sort(here.map { it.file }).first().path
        }
    }
}

/**
 * What happened to [picked] files, of which [moved] are now in the vault and [hidden] stayed outside
 * to keep their location, [fromDownloads] of them picked there, in as few words as it takes.
 */
internal fun moveInMessage(
    moved: List<MovedIn>, picked: Int, tab: GalleryTab, stopped: Boolean, hidden: Int = 0, fromDownloads: Int = 0,
): String = buildString {
    // There Hida can't tell a location that Android hides from one that was never there.
    val again = when (fromDownloads) {
        0 -> ""
        hidden -> ". Pick ${if (hidden == 1) "it" else "them"} from your phone’s storage, not Downloads"
        else -> ". Pick those under Downloads from your phone’s storage instead"
    }
    if (hidden > 0 && hidden == picked) {
        append("Nothing was moved, so no location is lost").append(again)
        return@buildString
    }
    if (moved.isEmpty()) {
        append(if (stopped) "Stopped. Nothing was moved" else "Couldn’t move the files in")
        return@buildString
    }
    val known = moved.count { it.alreadyThere }
    val fresh = moved.size - known
    val elsewhere = moved.count { it.file.tab != tab }
    append(
        if (fresh == 0) "Already in the vault: ${countLabel(known, "file", "files")}"
        else "Moved ${countLabel(fresh, "file", "files")} into the vault"
    )
    if (fresh > 0 && known > 0) append(". $known ${if (known == 1) "was" else "were"} already there")
    if (elsewhere == moved.size) append(". See ${moved.first().file.tab.title}")
    else if (elsewhere > 0) append(". $elsewhere went to their own section")
    val left = moved.count { !it.originalRemoved }
    if (left > 0) append(". Couldn’t delete ${countLabel(left, "original", "originals")}, so ${if (left == 1) "it is" else "they are"} still outside")
    if (hidden > 0) append(". $hidden stayed outside, so ${if (hidden == 1) "its location isn’t" else "their locations aren’t"} lost").append(again)
    val failed = picked - moved.size - hidden
    if (failed > 0) append(if (stopped) ". Stopped" else ". $failed couldn’t be moved")
}

/**
 * Asks for the permission without which Android blanks the place a photo or video was taken, then
 * moves the files that waited for it. Only when picked files need it, and never up front.
 */
@Composable
private fun LocationPermission() {
    val app = LocalApp.current
    val ui = app.gallery
    val waiting = ui.locationHidden ?: return
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        app.pickerOpen = false
        app.touch()
        ui.locationHidden = null
        // Whatever the answer: "Select photos" counts as a no here, but may be enough for these.
        app.importInto(waiting.uris, waiting.tab, waiting.folderId, askedForLocation = true)
    }
    val count = waiting.uris.size
    ConfirmDialog(
        icon = MediaIcons.AddPhotoAlternate,
        title = "Keep the location of ${countLabel(count, "file", "files")}?",
        body = "Android hides where ${if (count == 1) "it was" else "they were"} taken from Hida, and moving ${if (count == 1) "it" else "them"} in now " +
            "would lose that for good. To keep it, choose “Allow all” in Android’s next question.",
        confirmLabel = "Continue",
        destructive = false,
        dismissLabel = "Not now",
        onDismiss = {
            ui.locationHidden = null
            app.toaster.show(moveInMessage(emptyList(), count, waiting.tab, stopped = false, hidden = count))
        },
        onConfirm = {
            app.pickerOpen = true
            permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        },
    )
}

/** Android 8 and 9: asks, once per unlock, for the folder that "Move out" writes to. */
@Composable
internal fun MoveOutFolderPicker() {
    val app = LocalApp.current
    val ui = app.gallery
    var asking by remember { mutableStateOf<List<String>>(emptyList()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        app.pickerOpen = false
        app.touch()
        val paths = asking
        asking = emptyList()
        if (tree == null) {
            if (paths.isNotEmpty()) app.toaster.show("Nothing was moved")
        } else {
            ui.moveOutTree = tree
            app.moveOut(paths)
        }
    }
    val waiting = ui.moveOutWaiting
    LaunchedEffect(waiting) {
        if (waiting == null) return@LaunchedEffect
        ui.moveOutWaiting = null
        asking = waiting
        if (!app.openPicker(picker, null)) asking = emptyList()
    }
}

/** Asks about [files] by name when there is only one. */
internal fun moveOutTitle(files: List<MediaFile>): String =
    if (files.size == 1) "Move “${files[0].shortName()}” out?" else "Move ${countLabel(files.size)} out?"

/** What moving [count] files out does, and where they go: first what changes for them, then the place. */
internal fun moveOutBody(count: Int, choosesFolder: Boolean): String {
    val one = count == 1
    return (if (one) "It leaves the vault, and other apps can see it. " else "They leave the vault, and other apps can see them. ") + when {
        choosesFolder -> "You choose the folder next."
        one -> "It goes back to the folder it came from, or to one named Restored."
        else -> "They go back to the folders they came from, or to one named Restored."
    }
}

/** A name for the middle of a sentence: a long one loses its middle, never its extension. */
internal fun MediaFile.shortName(): String = displayName.let { if (it.length <= 30) it else it.take(15).trimEnd() + "…" + it.takeLast(14).trimStart() }

/** Decrypts files back into the phone's shared storage and removes them from the vault. */
internal fun AppState.moveOut(paths: List<String>) {
    val ui = gallery
    if (paths.isEmpty()) return
    if (ui.job != null) {
        toaster.show("Wait for the current job to finish")
        return
    }
    val tree = ui.moveOutTree
    if (vault.exportNeedsFolder && tree == null) {
        // Android 8 and 9: MoveOutFolderPicker asks for a folder, then calls this again.
        ui.moveOutWaiting = paths
        return
    }
    val job = LongJob("Moving out", paths.size)
    ui.job = job
    ui.launch {
        var moved = 0
        for (path in paths) {
            if (job.cancelled || !vault.isVaultUnlocked()) break
            val done = runCatching { if (tree != null) vault.exportMediaTo(path, tree) else vault.exportMedia(path) }
            if (done.getOrDefault(false)) {
                moved++
                dropMedia(setOf(path))
            }
            job.done++
            touch()
        }
        ui.job = null
        val left = paths.size - moved
        toaster.show(
            when {
                moved == 0 -> if (job.cancelled) "Stopped. Nothing was moved" else "Couldn’t move ${if (left == 1) "it" else "them"} out. Try again."
                left == 0 -> "Moved ${countLabel(moved)} to your phone’s storage"
                else -> "Moved ${countLabel(moved)}. $left stayed in the vault"
            }
        )
    }
}
