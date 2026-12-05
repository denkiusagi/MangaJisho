package app.mangajisho.ui.anki

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ImageNotSupported
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mangajisho.MangaJishoApp
import app.mangajisho.anki.AnkiBackendKind
import app.mangajisho.anki.AnkiCardPageBuilder
import app.mangajisho.anki.AnkiCardRecord
import app.mangajisho.anki.AnkiManager
import app.mangajisho.anki.AnkiSettings
import app.mangajisho.anki.CardImageState
import app.mangajisho.anki.backend.AnkiDroidBackend
import app.mangajisho.anki.backend.AnkiDroidMediaAccess
import app.mangajisho.anki.cardImageState
import app.mangajisho.anki.encodeScreenshot
import app.mangajisho.anki.imageFileNames
import app.mangajisho.overlay.AppToast
import app.mangajisho.overlay.SideTabAccessibilityService
import app.mangajisho.ui.AnimatedScreenContent
import app.mangajisho.ui.ScreenHeader
import app.mangajisho.ui.TwoPanelBox
import app.mangajisho.ui.rememberIsTabletUi
import app.mangajisho.ui.search.AnkiScreenshotOverlay
import app.mangajisho.ui.search.SCREENSHOT_HIDE_SETTLE_MS
import app.mangajisho.ui.search.captureWindowRegion
import app.mangajisho.ui.search.rememberActivity
import app.mangajisho.ui.settings.widgets.InfoPreferenceRow
import app.mangajisho.ui.settings.widgets.secondaryItemAlpha
import app.mangajisho.ui.theme.DictionaryPageTheme
import app.mangajisho.ui.theme.resolveDictionaryPageTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Anki tab: every note in Anki matching the configured card formats' decks and
 * note types, newest-first, loaded lazily as the user scrolls (Anki is the
 * source of truth). Rows can be swiped (direction configurable in Anki
 * settings) to delete the card from Anki. Tapping a row opens the full card;
 * tapping a row's thumbnail opens that screenshot full-screen. The image viewer
 * (and its replace flow) is shared so it works from both the list and the card
 * detail.
 */
@Composable
fun AnkiScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = rememberActivity()
    val manager = remember { (context.applicationContext as MangaJishoApp).ankiManager }
    val cards by manager.browser.cards.collectAsState()
    val hasMore by manager.browser.hasMore.collectAsState()
    val loading by manager.browser.loading.collectAsState()
    val error by manager.browser.error.collectAsState()
    val settings by manager.settings.collectAsState()
    val scope = rememberCoroutineScope()
    // The Anki tab has its own tablet toggle (Settings → Anki → Card list), so
    // it can stay single-pane independently of the app-wide Tablet mode.
    val isTablet = rememberIsTabletUi() && settings.ankiTabletMode

    // Lazy: only touch Anki when the tab is actually opened (never at launch).
    LaunchedEffect(Unit) { manager.browser.refreshIfNeeded() }

    // Re-read Anki when the app returns to the foreground: cards may have been
    // edited in AnkiDroid while we were backgrounded (MainActivity.onStop marks
    // the list stale), so the visible list would otherwise keep the old images.
    val lifecycleOwner = LocalLifecycleOwner.current
    // Bumped on every resume: children key re-probes (media access check) on it
    // instead of on recomposition, so returning from the permission screen or
    // the picker re-evaluates without an extra probe per frame.
    var resumeTick by remember { mutableLongStateOf(0L) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                scope.launch { manager.browser.refreshIfNeeded() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun toast(message: String) = AppToast.show(context, message)

    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var replaceTargetId by remember { mutableStateOf<Long?>(null) }
    var pickingScreenshot by rememberSaveable { mutableStateOf(false) }
    var captureHiding by remember { mutableStateOf(false) }
    var pickerVisible by remember { mutableStateOf(true) }
    var unavailableId by rememberSaveable { mutableStateOf<Long?>(null) }

    val selected = selectedId?.let { id -> cards.firstOrNull { it.noteId == id } }
    val viewer = viewerId?.let { id -> cards.firstOrNull { it.noteId == id } }
    val unavailable = unavailableId?.let { id -> cards.firstOrNull { it.noteId == id } }

    // Tablet: the right pane is never empty on arrival — show the newest card
    // (once; deselecting it must not immediately re-select).
    var autoSelected by remember { mutableStateOf(false) }
    LaunchedEffect(isTablet, cards) {
        if (isTablet && !autoSelected && selectedId == null && cards.isNotEmpty()) {
            selectedId = cards.first().noteId
            autoSelected = true
        }
    }

    BackHandler(enabled = pickingScreenshot) {
        pickingScreenshot = false
        replaceTargetId = null
    }
    BackHandler(enabled = !pickingScreenshot && viewerId != null) { viewerId = null }
    BackHandler(enabled = !pickingScreenshot && viewerId == null && selectedId != null) {
        selectedId = null
    }

    // In-app screenshot picker: make the accessibility side tab the hide/re-show
    // (eye) toggle for as long as the picker is up — the same behaviour the
    // popup add flow gets from the service-hosted overlay.
    DisposableEffect(pickingScreenshot) {
        val service = SideTabAccessibilityService.instance
        if (pickingScreenshot && service != null) {
            pickerVisible = true
            service.startInAppSelectionSession(
                onToggle = { visible -> pickerVisible = visible },
                onCancel = {
                    pickerVisible = false
                    pickingScreenshot = false
                    replaceTargetId = null
                }
            )
            onDispose { service.endInAppSelectionSession() }
        } else {
            onDispose { }
        }
    }

    val listContent: @Composable () -> Unit = {
        AnkiCardList(
            cards = cards,
            settings = settings,
            manager = manager,
            hasMore = hasMore,
            loading = loading,
            error = error,
            showKey = resumeTick,
            onOpen = { selectedId = it.noteId },
            onImageClick = { viewerId = it.noteId },
            onAddScreenshot = {
                replaceTargetId = it.noteId
                pickingScreenshot = true
            },
            onUnavailableImage = { unavailableId = it.noteId },
            onLoadMore = { scope.launch { manager.browser.loadMore() } },
            onHardRefresh = {
                scope.launch {
                    manager.hardRefresh()
                    toast("Reloaded from Anki")
                }
            }
        )
    }
    val detailContent: @Composable (AnkiCardRecord) -> Unit = { record ->
        AnkiCardDetail(
            record = record,
            manager = manager,
            settings = settings,
            onImageClick = { viewerId = it.noteId },
            onBack = { selectedId = null }
        )
    }

    Box(modifier.fillMaxSize()) {
        if (isTablet) {
            TwoPanelBox(
                startContent = listContent,
                endContent = {
                    AnimatedScreenContent(
                        targetState = selected,
                        forward = true,
                        contentKey = { it?.noteId ?: -1L }
                    ) { record ->
                        if (record != null) detailContent(record) else EmptyAnkiPane()
                    }
                }
            )
        } else {
            AnimatedScreenContent(
                targetState = selected,
                forward = selected != null,
                contentKey = { it?.noteId ?: -1L }
            ) { record ->
                if (record != null) detailContent(record) else listContent()
            }
        }

        if (pickingScreenshot && pickerVisible && !captureHiding) {
            fun capture(rect: android.graphics.Rect) {
                val targetId = replaceTargetId
                scope.launch {
                    captureHiding = true
                    // Hide the side tab and let the overlay leave the
                    // composition so the copy captures the clean window
                    // underneath (neither our overlay nor the tab may appear).
                    val service = SideTabAccessibilityService.instance
                    service?.hideSideTabForInAppCapture()
                    // Let the tab window leave the display, then let the overlay
                    // leave the composition, before the copy.
                    delay(SCREENSHOT_HIDE_SETTLE_MS)
                    withFrameNanos { }
                    val bitmap = activity?.let { captureWindowRegion(it, rect) }
                    service?.restoreSideTabAfterInAppCapture()
                    captureHiding = false
                    pickingScreenshot = false
                    replaceTargetId = null
                    val upload = if (bitmap != null) {
                        withContext(Dispatchers.Default) {
                            encodeScreenshot(
                                bitmap,
                                settings.screenshotFormat,
                                settings.screenshotQuality
                            )
                        }.also { runCatching { bitmap.recycle() } }
                    } else {
                        null
                    }
                    if (targetId == null) return@launch
                    if (upload == null) {
                        toast("Couldn't capture screenshot")
                        return@launch
                    }
                    val message = manager.replaceCardScreenshot(targetId, upload)
                    if (message == null) {
                        toast("Screenshot updated")
                    } else {
                        toast("Screenshot failed: $message")
                    }
                }
            }
            AnkiScreenshotOverlay(
                onConfirm = { rect -> capture(rect) },
                onCancel = {
                    pickingScreenshot = false
                    replaceTargetId = null
                },
                onFullScreenshot = {
                    capture(android.graphics.Rect(0, 0, Int.MAX_VALUE, Int.MAX_VALUE))
                }
            )
        }
    }

    if (viewer != null) {
        viewer.screenshotPath?.let { path ->
            CardImageViewer(
                path = path,
                onClose = { viewerId = null },
                onChangeScreenshot = {
                    replaceTargetId = viewer.noteId
                    viewerId = null
                    pickingScreenshot = true
                }
            )
        }
    }

    if (unavailable != null) {
        UnavailableImageDialog(
            record = unavailable,
            settings = settings,
            onDismiss = { unavailableId = null },
            onChange = {
                replaceTargetId = unavailable.noteId
                unavailableId = null
                pickingScreenshot = true
            }
        )
    }
}

/** Right-pane placeholder shown on tablets when no card is selected. */
@Composable
private fun EmptyAnkiPane() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            "Select a card",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.secondaryItemAlpha()
        )
    }
}

@Composable
private fun AnkiCardList(
    cards: List<AnkiCardRecord>,
    settings: AnkiSettings,
    manager: AnkiManager,
    hasMore: Boolean,
    loading: Boolean,
    error: String?,
    showKey: Long,
    onOpen: (AnkiCardRecord) -> Unit,
    onImageClick: (AnkiCardRecord) -> Unit,
    onAddScreenshot: (AnkiCardRecord) -> Unit,
    onUnavailableImage: (AnkiCardRecord) -> Unit,
    onLoadMore: () -> Unit,
    onHardRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // The probe is a binder round-trip, so it runs on IO and only when the
    // list is (re)shown or the backend changes — never on every recomposition.
    // Null until the first probe lands, so the banner never flashes for users
    // who already have access.
    var needsMediaAccess by remember {
        mutableStateOf<Boolean?>(null)
    }
    LaunchedEffect(settings.backend, showKey) {
        val needs = settings.backend == AnkiBackendKind.ANKIDROID
        needsMediaAccess = needs && withContext(Dispatchers.IO) {
            !AnkiDroidBackend.canReadExternalMedia(context)
        }
    }
    // Permission-free alternative to "All files access": a persisted folder
    // grant to AnkiDroid's collection.media (returning from the picker resumes
    // the app, which refreshes and recomputes [needsMediaAccess]).
    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) AnkiDroidMediaAccess.setTreeUri(context, uri) }
    val currentSize by rememberUpdatedState(cards.size)
    val currentHasMore by rememberUpdatedState(hasMore)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)

    // Infinite scroll: pull the next window when the user nears the bottom.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (currentHasMore && lastVisible >= currentSize - LOAD_MORE_THRESHOLD) {
                    currentOnLoadMore()
                }
            }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
        ) {
            ScreenHeader(title = "Anki") {
                IconButton(
                    onClick = onHardRefresh,
                    enabled = !loading,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Reload from Anki")
                }
            }
            if (needsMediaAccess == true) {
                MediaAccessBanner(
                    onGrant = { AnkiDroidBackend.openMediaAccessSettings(context) },
                    onPickFolder = { folderLauncher.launch(null) }
                )
            }
            when {
                cards.isEmpty() && loading -> LoadingState()
                cards.isEmpty() && error != null -> ErrorAnkiState(error)
                cards.isEmpty() -> EmptyAnkiState()
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(cards, key = { it.noteId }) { record ->
                        SwipeableCardRow(
                            swipeLeftAction = settings.swipeLeftAction,
                            swipeRightAction = settings.swipeRightAction,
                            confirmDeletion = settings.confirmDelete,
                            onDelete = {
                                scope.launch {
                                    val message = manager.deleteCard(record.noteId)
                                    if (message != null) {
                                        AppToast.show(context, "Delete failed: $message")
                                    }
                                }
                            },
                            onClick = { onOpen(record) },
                            modifier = Modifier.animateItem()
                        ) { armed ->
                            AnkiCardRow(
                                record = record,
                                thumbnailEnabled = !armed,
                                onThumbnailClick = { onImageClick(record) },
                                onAddScreenshot = { onAddScreenshot(record) },
                                onUnavailableImage = { onUnavailableImage(record) }
                            )
                        }
                    }
                    if (hasMore) {
                        item(key = "loading-more") { LoadingFooter() }
                    }
                }
            }
        }
    }
}

/** Window distance from the end that triggers the next page load. */
private const val LOAD_MORE_THRESHOLD = 3

@Composable
private fun LoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun LoadingFooter() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

/**
 * Shown when the AnkiDroid backend is active but the app can't read
 * AnkiDroid's media — without it, screenshots on cards created elsewhere
 * can't be displayed.
 */
@Composable
private fun MediaAccessBanner(onGrant: () -> Unit, onPickFolder: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            "Some card images need access to AnkiDroid's media. Allow access, " +
                "or pick the AnkiDroid folder (no special permission needed).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onGrant) { Text("Allow") }
            TextButton(onClick = onPickFolder) { Text("Pick folder") }
        }
    }
}

@Composable
private fun ErrorAnkiState(message: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Outlined.School,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(16.dp))
        Text("Couldn't load cards", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.secondaryItemAlpha()
        )
    }
}

@Composable
private fun EmptyAnkiState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Outlined.School,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(16.dp))
        Text("No cards yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Words you send to Anki from the dictionary or the OCR popup will show up here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.secondaryItemAlpha()
        )
    }
}

@Composable
private fun AnkiCardRow(
    record: AnkiCardRecord,
    thumbnailEnabled: Boolean,
    onThumbnailClick: () -> Unit,
    onAddScreenshot: () -> Unit,
    onUnavailableImage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                record.expression.ifBlank { "—" },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (record.sentence.isNotBlank()) {
                Text(
                    record.sentence,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .secondaryItemAlpha()
                )
            }
        }
        when (remember(record.fields, record.screenshotPath) { cardImageState(record) }) {
            CardImageState.OK -> record.screenshotPath?.let { path ->
                CardThumbnail(path = path, enabled = thumbnailEnabled, onClick = onThumbnailClick)
            }
            CardImageState.UNREADABLE -> ImagePlaceholderTile(
                enabled = thumbnailEnabled,
                onClick = onUnavailableImage,
                icon = Icons.Outlined.ImageNotSupported,
                contentDescription = "Image unavailable",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
            CardImageState.NONE -> ImagePlaceholderTile(
                enabled = thumbnailEnabled,
                onClick = onAddScreenshot,
                icon = Icons.Outlined.AddPhotoAlternate,
                contentDescription = "Add screenshot"
            )
        }
    }
}

/** 48dp tappable image slot used for the two placeholders (add / unavailable). */
@Composable
private fun ImagePlaceholderTile(
    enabled: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
    }
}

/** Tiny square screenshot thumbnail; tapping it opens the full image. */
@Composable
private fun CardThumbnail(
    path: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun AnkiCardDetail(
    record: AnkiCardRecord,
    manager: AnkiManager,
    settings: AnkiSettings,
    onImageClick: (AnkiCardRecord) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appearanceManager = remember {
        (context.applicationContext as MangaJishoApp).appearanceManager
    }
    val appearance by appearanceManager.state.collectAsState()
    val theme = remember(appearance) {
        resolveDictionaryPageTheme(context, appearance, appearance.mainUseAppBackground)
    }
    val scope = rememberCoroutineScope()
    fun toast(message: String) = AppToast.show(context, message)

    var editing by rememberSaveable(record.noteId) { mutableStateOf(false) }
    var draft by remember(record.noteId) { mutableStateOf(record.fields) }
    var saving by remember(record.noteId) { mutableStateOf(false) }
    var error by remember(record.noteId) { mutableStateOf<String?>(null) }
    var confirmDeleteDialog by rememberSaveable(record.noteId) { mutableStateOf(false) }
    var deleting by remember(record.noteId) { mutableStateOf(false) }

    fun performDelete() {
        deleting = true
        scope.launch {
            val message = manager.deleteCard(record.noteId)
            deleting = false
            if (message == null) {
                toast("Deleted from Anki")
                onBack()
            } else {
                toast("Delete failed: $message")
            }
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding()
                )
        ) {
            ScreenHeader(
                title = record.expression.ifBlank { "Card" },
                onBack = {
                    if (editing) {
                        editing = false
                        draft = record.fields
                        error = null
                    } else {
                        onBack()
                    }
                },
                actions = {
                    if (editing) {
                        IconButton(
                            onClick = {
                                saving = true
                                error = null
                                scope.launch {
                                    val message = manager.updateCardFields(record.noteId, draft)
                                    saving = false
                                    if (message == null) {
                                        editing = false
                                    } else {
                                        error = message
                                    }
                                }
                            },
                            enabled = !saving
                        ) {
                            if (saving) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Check, contentDescription = "Save")
                            }
                        }
                        IconButton(
                            onClick = {
                                editing = false
                                draft = record.fields
                                error = null
                            },
                            enabled = !saving
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel editing")
                        }
                    } else {
                        IconButton(onClick = {
                            draft = record.fields
                            error = null
                            editing = true
                        }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit card")
                        }
                        IconButton(
                            onClick = {
                                if (settings.confirmDelete) {
                                    confirmDeleteDialog = true
                                } else {
                                    performDelete()
                                }
                            },
                            enabled = !deleting
                        ) {
                            if (deleting) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete card")
                            }
                        }
                    }
                }
            )

            error?.let { message ->
                Text(
                    "Couldn't save: $message",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            if (editing) {
                CardFieldsEditor(
                    fields = draft,
                    onFieldChange = { name, value ->
                        draft = LinkedHashMap(draft).apply { put(name, value) }
                    }
                )
            } else {
                CardPreview(
                    record = record,
                    manager = manager,
                    theme = theme,
                    onImageClick = { if (record.screenshotPath != null) onImageClick(record) }
                )
            }
        }
    }

    if (confirmDeleteDialog) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDialog = false },
            title = { Text("Delete this card?") },
            text = {
                Text(
                    "This removes \"${record.expression.ifBlank { "the card" }}\" from Anki. " +
                        "This can't be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteDialog = false
                    performDelete()
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Explains why a card's image can't be shown and offers the same replacement
 * flow as a missing screenshot. The reason depends on the backend: with
 * AnkiDroid and no media access the image is locked in app-private storage
 * (Play-Store builds), otherwise the referenced file couldn't be loaded.
 */
@Composable
private fun UnavailableImageDialog(
    record: AnkiCardRecord,
    settings: AnkiSettings,
    onDismiss: () -> Unit,
    onChange: () -> Unit
) {
    val context = LocalContext.current
    // Composed only while this dialog is open, so the probe is not a
    // per-recomposition cost — a synchronous read keeps the message correct on
    // the first frame instead of flashing the wrong branch.
    val canReadMedia = settings.backend != AnkiBackendKind.ANKIDROID ||
        AnkiDroidBackend.canReadExternalMedia(context)
    val fileName = remember(record.fields) { imageFileNames(record.fields.values).firstOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Image not available") },
        text = {
            Column {
                Text(
                    if (canReadMedia) {
                        "This card references an image that couldn't be loaded from " +
                            "Anki's media collection."
                    } else {
                        "This AnkiDroid build stores its images in app-private storage " +
                            "that other apps can't read, so MangaJisho can't display them. " +
                            "Use the F-Droid/GitHub build of AnkiDroid with a shared folder, " +
                            "or connect AnkiConnect, to show them."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                if (fileName != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        fileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.secondaryItemAlpha()
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "You can replace it with a new screenshot captured on this device.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onChange) { Text("Change screenshot") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/** One editable text field per card field (raw HTML values). */
@Composable
private fun CardFieldsEditor(
    fields: Map<String, String>,
    onFieldChange: (String, String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        InfoPreferenceRow("Fields contain the card's HTML. Edit the raw values and save.")
        if (fields.isEmpty()) {
            InfoPreferenceRow("This card has no editable fields.")
        }
        fields.forEach { (name, value) ->
            TextField(
                value = value,
                onValueChange = { onFieldChange(name, it) },
                label = { Text(name) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                minLines = 1
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CardPreview(
    record: AnkiCardRecord,
    manager: AnkiManager,
    theme: DictionaryPageTheme,
    onImageClick: () -> Unit
) {
    val context = LocalContext.current
    val latestImageClick = rememberUpdatedState(onImageClick)
    val borderHex = remember(theme) {
        "#%06X".format(theme.scheme.outlineVariant.toArgb() and 0xFFFFFF)
    }
    val html = remember(record, theme, borderHex) {
        AnkiCardPageBuilder.build(
            record = record,
            dark = theme.dark,
            backgroundHex = theme.backgroundHex,
            textHex = theme.textHex,
            mutedHex = theme.mutedHex,
            borderHex = borderHex
        )
    }
    val baseUrl = "file://" + manager.cardStore.mediaDirPath.trimEnd('/') + "/"

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            // The card page only needs its own image-tap relay; everything else
            // is blocked so the read-only preview can't navigate away.
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (request.url.toString().startsWith(AnkiCardPageBuilder.IMAGE_OPEN_URL)) {
                        latestImageClick.value()
                    }
                    return true
                }
            }
        }
    }
    val lastLoaded = remember { mutableStateOf<String?>(null) }

    // Keyed on Unit on purpose: [webView] is remembered across record changes
    // (a field edit re-renders into the same instance), so it must be destroyed
    // only when the preview leaves composition, not per record.
    DisposableEffect(Unit) {
        onDispose { runCatching { webView.destroy() } }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { webView },
        update = { view ->
            view.setBackgroundColor(theme.background.toArgb())
            if (lastLoaded.value != html) {
                lastLoaded.value = html
                view.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
            }
        }
    )
}

/**
 * Full-screen image viewer for a card's screenshot: tap outside (or the X) to
 * close, pencil to pick replacement region (overwrites the screenshot).
 */
@Composable
private fun CardImageViewer(
    path: String,
    onClose: () -> Unit,
    onChangeScreenshot: () -> Unit
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() },
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val size = fittedSize(bmp.width, bmp.height, maxWidth, maxHeight)
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(size.first, size.second)
                            // Consume taps on the image so only the area around
                            // it closes the viewer.
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                    )
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onChangeScreenshot) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Change screenshot",
                        tint = Color.White
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }
    }
}

/** Largest box of [width]x[height] aspect that fits inside [maxW]x[maxH]. */
private fun fittedSize(width: Int, height: Int, maxW: Dp, maxH: Dp): Pair<Dp, Dp> {
    if (width <= 0 || height <= 0) return maxW to maxH
    val aspect = width.toFloat() / height.toFloat()
    val boxAspect = maxW.value / maxH.value
    return if (aspect > boxAspect) {
        maxW to (maxW / aspect)
    } else {
        (maxH * aspect) to maxH
    }
}
