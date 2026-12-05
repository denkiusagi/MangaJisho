package app.mangajisho.ui.search

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mangajisho.anki.AnkiButtonRenderer
import app.mangajisho.audio.AudioButtonRenderer
import app.mangajisho.overlay.AppToast
import app.mangajisho.overlay.SideTabAccessibilityService
import app.mangajisho.ui.rememberIsTabletUi
import app.mangajisho.webview.DictionaryWebViewClient
import app.mangajisho.webview.RESULT_BASE_URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel

class SearchViewModelFactory(private val context: android.content.Context) :
    ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        return SearchViewModel(context) as T
    }
}

@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    // Opens Settings -> Dictionaries (the "add dictionaries" deep link from
    // the no-dictionaries empty state).
    onOpenDictionaries: () -> Unit = {},
    // One-shot lookup from another tab (the OCR tab's image stage): searched
    // like a followed dictionary link (the current query goes to the back
    // history) and consumed immediately.
    pendingExternalQuery: String? = null,
    onPendingExternalQueryConsumed: () -> Unit = {},
    viewModel: SearchViewModel = viewModel(factory = SearchViewModelFactory(LocalContext.current.applicationContext))
) {
    val state by viewModel.uiState.collectAsState()
    val externalResourcesAllowed by viewModel.externalResourcesAllowed.collectAsState()
    val html = state.debugHtml ?: state.html
    val ankiMessage by viewModel.ankiMessage.collectAsState()
    val audioMessage by viewModel.audioMessage.collectAsState()
    val toastContext = LocalContext.current
    LaunchedEffect(pendingExternalQuery) {
        val query = pendingExternalQuery
        if (!query.isNullOrBlank()) {
            viewModel.onLinkLookup(query)
            onPendingExternalQueryConsumed()
        }
    }
    LaunchedEffect(ankiMessage) {
        val message = ankiMessage
        if (message != null) {
            AppToast.show(toastContext, message)
            viewModel.clearAnkiMessage()
        }
    }
    LaunchedEffect(audioMessage) {
        val message = audioMessage
        if (message != null) {
            AppToast.show(toastContext, message)
            viewModel.clearAudioMessage()
        }
    }

    // Page background resolved from the appearance settings (app theme colour
    // or the dictionary's own background). Drives both the rendered page and
    // the WebView canvas so they never flash a different colour on load.
    val pageTheme by viewModel.pageTheme.collectAsState()
    var resultWebView by remember { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    val activity = rememberActivity()
    val isTablet = rememberIsTabletUi()

    // In-app screenshot add: the ViewModel emits a request, this layer shows
    // the OCR selection overlay over the whole screen, captures the picked
    // region via PixelCopy, and reports the bitmap back. The overlay is
    // hidden for one frame before the copy so it never appears in the shot,
    // and stays hidden until the add completes (the request clears then).
    val screenshotRequest by viewModel.screenshotRequest.collectAsState()
    var captureHiding by remember { mutableStateOf(false) }
    var pickerVisible by remember { mutableStateOf(true) }
    LaunchedEffect(screenshotRequest) { captureHiding = false }

    // While the in-app picker is up, the accessibility side tab acts as its
    // hide/re-show (eye) toggle — the same behaviour the popup add flow gets
    // from the service-hosted overlay.
    val pickerActive = screenshotRequest != null
    DisposableEffect(pickerActive) {
        val service = SideTabAccessibilityService.instance
        if (pickerActive && service != null) {
            pickerVisible = true
            service.startInAppSelectionSession(
                onToggle = { visible -> pickerVisible = visible },
                onCancel = { viewModel.onScreenshotCancelled() }
            )
            onDispose { service.endInAppSelectionSession() }
        } else {
            onDispose { }
        }
    }

    // Source prompt (after the screenshot step): a small dialog asking for a
    // free-text source stored in the `{source}` field.
    val sourceRequest by viewModel.sourceRequest.collectAsState()

    Box(modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->
        // Tablet: keep dictionary entries to a comfortable reading measure
        // instead of letting definition lines run the full width of the screen.
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .then(if (isTablet) Modifier.widthIn(max = 900.dp) else Modifier.fillMaxWidth())
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 8.dp)
        ) {
        TextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Look up a word…") },
            leadingIcon = {
                if (state.debugHtml != null) {
                    IconButton(onClick = viewModel::clearDebug) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                } else if (state.canGoBack) {
                    IconButton(onClick = viewModel::onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                } else {
                    Icon(Icons.Filled.Search, contentDescription = null)
                }
            },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )
        Spacer(Modifier.height(8.dp))

        val progress = state.importProgress
        if (progress != null && progress.total > 0) {
            val percent = ((progress.overallFraction() * 100).toInt())
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.width(16.dp).height(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Importing dictionary \"${progress.currentZip}\"… $percent%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        when {
            state.loadingDictionaries -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text("Importing dictionaries…")
                    }
                }
            }

            state.dictionaries.isEmpty() -> {
                EmptySearchHint(
                    icon = Icons.Outlined.Inventory2,
                    text = "No dictionaries installed"
                ) {
                    TextButton(onClick = onOpenDictionaries) {
                        Text("Add dictionaries")
                    }
                }
            }

            state.error != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Error: ${state.error}",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            else -> {
                // Mount the WebView up-front (blank, themed background) so the
                // first result only loads data into an already-attached view.
                // Attaching a fresh WebView to the window at the same moment it
                // starts rendering its first page causes a whole-screen flicker.
                // Loading / empty states are overlaid on top of the view.
                // weight(1f) + clipToBounds guarantee the results area never
                // overlaps the search box above it.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds()
                ) {
                    ResultWebView(
                        html,
                        backgroundColor = pageTheme.background.toArgb(),
                        onLookupTerm = viewModel::onLinkLookup,
                        onAnkiAction = { entry, format ->
                            // Patched in place through our own page scripts
                            // (no reload, no scroll jump).
                            viewModel.onAnkiAdd(entry, format) { button ->
                                resultWebView?.patchAnki(
                                    entry, format,
                                    AnkiButtonRenderer.renderButton(entry, button)
                                )
                            }
                        },
                        onAnkiDuplicate = viewModel::onAnkiDuplicate,
                        onAudioAction = { entry ->
                            viewModel.onAudioPlay(entry) { state ->
                                resultWebView?.patchAudio(
                                    entry, AudioButtonRenderer.renderButton(entry, state)
                                )
                            }
                        },
                        onAudioDebugOpen = { entry ->
                            viewModel.onAudioDebugOpen(entry) { loading ->
                                resultWebView?.patchAudioDebug(
                                    entry, AudioButtonRenderer.renderDebugButton(entry, loading)
                                )
                            }
                        },
                        onAudioDebugPlay = viewModel::onAudioDebugPlay,
                        onWebViewCreated = { resultWebView = it },
                        allowExternalResources = externalResourcesAllowed,
                        resetScrollKey = state.query + "|" + (state.debugHtml != null)
                    )
                    when {
                        state.searching -> {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        state.query.isBlank() -> {
                            EmptySearchHint(
                                icon = Icons.AutoMirrored.Outlined.MenuBook,
                                text = "Search Dictionaries"
                            )
                        }

                        html.isNullOrBlank() -> {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No results for \"${state.query}\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }
    }
        // Region picker for Anki `{screenshot}` adds (in-app prompt toggle):
        // sits above everything while a request is pending.
        if (screenshotRequest != null && pickerVisible && !captureHiding) {
            fun capture(rect: Rect) {
                scope.launch {
                    captureHiding = true
                    // Hide the side tab and let the overlay leave the
                    // composition so the copy captures the clean window
                    // underneath (neither our overlay nor the tab may appear).
                    val service = SideTabAccessibilityService.instance
                    service?.hideSideTabForInAppCapture()
                    // Let the tab window leave the display, then let the
                    // overlay leave the composition, before the copy.
                    delay(SCREENSHOT_HIDE_SETTLE_MS)
                    withFrameNanos { }
                    val bitmap = if (activity != null) {
                        captureWindowRegion(activity, rect)
                    } else {
                        null
                    }
                    service?.restoreSideTabAfterInAppCapture()
                    if (bitmap != null) {
                        viewModel.onScreenshotCaptured(bitmap)
                    } else {
                        viewModel.onScreenshotFailed()
                    }
                }
            }
            AnkiScreenshotOverlay(
                onConfirm = { rect -> capture(rect) },
                onCancel = { viewModel.onScreenshotCancelled() },
                // Full-screen button: copy the whole window (clamped inside).
                onFullScreenshot = { capture(Rect(0, 0, Int.MAX_VALUE, Int.MAX_VALUE)) }
            )
        }

        // Source prompt: a dialog between the screenshot step and the add.
        val request = sourceRequest
        if (request != null) {
            var sourceText by remember(request) { mutableStateOf(request.initial) }
            AlertDialog(
                onDismissRequest = { viewModel.onSourceCancelled() },
                title = { Text("Source") },
                text = {
                    TextField(
                        value = sourceText,
                        onValueChange = { sourceText = it },
                        label = { Text("Source") },
                        placeholder = { Text("Book, chapter, episode…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.onSourceSubmitted(sourceText) }) {
                        Text("Add")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.onSourceCancelled() }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ResultWebView(
    html: String?,
    backgroundColor: Int,
    onLookupTerm: (String) -> Unit,
    onAnkiAction: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null,
    onAnkiDuplicate: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null,
    onAudioAction: ((entryIndex: Int) -> Unit)? = null,
    onAudioDebugOpen: ((entryIndex: Int) -> Unit)? = null,
    onAudioDebugPlay: ((entryIndex: Int, sourceId: String, urlIndex: Int) -> Unit)? = null,
    /**
     * Scroll reset key: when it changes, the next load starts at the top;
     * otherwise the pre-reload scroll position is restored (state-only
     * re-renders like probe results never yank the user upward).
     */
    resetScrollKey: Any? = null,
    /** Whether dictionary CSS may fetch external HTTP(S) resources. */
    allowExternalResources: Boolean = false,
    onWebViewCreated: (WebView) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latestLookup = rememberUpdatedState(onLookupTerm)
    val latestAnki = rememberUpdatedState(onAnkiAction)
    val latestAnkiDuplicate = rememberUpdatedState(onAnkiDuplicate)
    val latestAudio = rememberUpdatedState(onAudioAction)
    val latestDebugOpen = rememberUpdatedState(onAudioDebugOpen)
    val latestDebugPlay = rememberUpdatedState(onAudioDebugPlay)
    val latestExternalResourcesAllowed = rememberUpdatedState(allowExternalResources)
    // See DictionaryPopupView scroll bookkeeping: only nonzero positions are
    // saved (a page that hasn't laid out yet reports 0), and the generation
    // guard restores only for the latest load (a superseded finish is
    // ignored instead of yanking mid-load).
    val pendingScrollY = remember { mutableStateOf<Int?>(null) }
    val pendingScrollGen = remember { mutableStateOf(0) }
    val loadGen = remember { mutableStateOf(0) }
    val lastResetKey = remember { mutableStateOf<Any?>(null) }
    val webView = remember {
        WebView(context).apply {
            webViewClient = DictionaryWebViewClient(
                onInternalLookup = { latestLookup.value(it) },
                onExternalLink = { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                },
                onAnkiAction = { entry, format -> latestAnki.value?.invoke(entry, format) },
                onAnkiDuplicate = { entry, format ->
                    latestAnkiDuplicate.value?.invoke(entry, format)
                },
                onAudioAction = { entry -> latestAudio.value?.invoke(entry) },
                onAudioDebugOpen = { entry -> latestDebugOpen.value?.invoke(entry) },
                onAudioDebugPlay = { entry, sourceId, index ->
                    latestDebugPlay.value?.invoke(entry, sourceId, index)
                },
                allowExternalResources = { latestExternalResourcesAllowed.value },
                onPageFinished = {
                    if (pendingScrollY.value != null && pendingScrollGen.value == loadGen.value) {
                        val y = pendingScrollY.value
                        pendingScrollY.value = null
                        post { scrollTo(0, y ?: 0) }
                    }
                }
            )
            // JavaScript is ON for our own UI scripts only (in-place button
            // updates via mjPatchAnki/mjPatchAudio/mjPatchAudioDebug): dictionary scripts are
            // stripped at render unless the user trusts the dictionary.
            settings.javaScriptEnabled = true
            settings.textZoom = 100
            // Start transparent so the freshly attached view is invisible until
            // the themed background is applied and real content is loaded.
            setBackgroundColor(0)
        }
    }
    // AnimatedContent recreates this composable when the tab leaves/returns;
    // without this the abandoned WebView (a native peer plus its client
    // callbacks) survives until finalization. update is not AndroidView's
    // onRelease — destroy belongs to a DisposableEffect exactly like here.
    DisposableEffect(Unit) {
        onDispose {
            runCatching { webView.destroy() }
        }
    }
    val lastLoaded = remember { mutableStateOf<String?>(null) }
    val lastResourcePolicy = remember { mutableStateOf<Boolean?>(null) }
    val latestCreated = rememberUpdatedState(onWebViewCreated)
    AndroidView(
        factory = { webView.also { latestCreated.value(it) } },
        update = {
            it.setBackgroundColor(backgroundColor)
            val content = html ?: ""
            val contentChanged = lastLoaded.value != content
            val resourcePolicyChanged = lastResourcePolicy.value != allowExternalResources
            if (contentChanged || resourcePolicyChanged) {
                // New query / debug open-close resets to the top; same-query
                // re-renders (probe, throbbers, resource policy) keep the scroll position.
                val reset = contentChanged && lastResetKey.value != resetScrollKey
                if (contentChanged) lastResetKey.value = resetScrollKey
                loadGen.value++
                val hadContent = !lastLoaded.value.isNullOrEmpty()
                lastLoaded.value = content
                lastResourcePolicy.value = allowExternalResources
                if (content.isNotEmpty()) {
                    if (!reset) {
                        // Re-stamp the generation even when the view reports 0
                        // (mid-load): the pending position stays valid.
                        val cur = it.scrollY
                        if (cur != 0) pendingScrollY.value = cur
                        pendingScrollGen.value = loadGen.value
                    } else {
                        pendingScrollY.value = null
                    }
                    // RESULT_BASE_URL gives the document a real origin so
                    // relative ?query= links resolve and reach the client.
                    it.loadDataWithBaseURL(RESULT_BASE_URL, content, "text/html", "utf-8", null)
                } else if (hadContent) {
                    pendingScrollY.value = null
                    // Cleared query / no results: drop the previous page so old
                    // results don't linger behind the empty-state message.
                    it.loadUrl("about:blank")
                }
            }
        },
        modifier = modifier.fillMaxSize()
    )
}

/**
 * In-place button updates through our own page scripts (no reload, so no
 * scroll jump). Markup is server-rendered with the same renderers as first
 * paint; entry/format are host integers and the HTML is JS-quoted.
 */
private fun WebView.patchAnki(entryIndex: Int, formatIndex: Int, buttonHtml: String) {
    val quoted = JSONObject.quote(buttonHtml)
    post {
        evaluateJavascript("try{mjPatchAnki($entryIndex,$formatIndex,$quoted)}catch(e){}", null)
    }
}

private fun WebView.patchAudio(entryIndex: Int, buttonHtml: String) {
    val quoted = JSONObject.quote(buttonHtml)
    post {
        evaluateJavascript("try{mjPatchAudio($entryIndex,$quoted)}catch(e){}", null)
    }
}

/**
 * Empty-state hint for the results area: a large, dimmed watermark icon with
 * a one-line caption beneath it, centered. Used for "no dictionaries
 * installed" (empty inventory box) and the idle "search dictionaries" prompt
 * (book). An optional trailing [action] (e.g. a subtle button) sits under the
 * caption.
 */
@Composable
private fun EmptySearchHint(
    icon: ImageVector,
    text: String,
    action: (@Composable () -> Unit)? = null
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (action != null) {
                Spacer(Modifier.height(4.dp))
                action()
            }
        }
    }
}

private fun WebView.patchAudioDebug(entryIndex: Int, buttonHtml: String) {
    val quoted = JSONObject.quote(buttonHtml)
    post {
        evaluateJavascript("try{mjPatchAudioDebug($entryIndex,$quoted)}catch(e){}", null)
    }
}
