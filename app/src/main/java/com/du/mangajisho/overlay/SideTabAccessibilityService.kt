package com.du.mangajisho.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.anki.AnkiAddResult
import com.du.mangajisho.anki.AnkiButtonState
import com.du.mangajisho.anki.AnkiDuplicateChecker
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.AnkiRenderContext
import com.du.mangajisho.capture.CapturePermissionActivity
import com.du.mangajisho.capture.ScreenCaptureService
import com.du.mangajisho.dictionary.JapaneseText
import com.du.mangajisho.dictionary.ResultPageBuilder
import de.manhhao.hoshi.LookupResult
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class SideTabAccessibilityService : AccessibilityService() {
    private lateinit var windowManager: WindowManager
    private var sideTabView: SideTabView? = null
    private var sideTabParams: WindowManager.LayoutParams? = null
    private var dragBaseX: Int? = null
    private var dragBaseY: Int? = null
    private var selectionOverlayView: SelectionOverlayView? = null
    private var selectionOverlayParams: WindowManager.LayoutParams? = null
    private var dictionaryPopupView: DictionaryPopupView? = null
    private var dictionaryPopupParams: WindowManager.LayoutParams? = null
    private var popupDragBaseX: Int? = null
    private var popupDragBaseY: Int? = null
    private var selectionLookupJob: Job? = null
    private var toastView: ToastOverlayView? = null
    private var toastParams: WindowManager.LayoutParams? = null
    /**
     * Last deck-probe result for the shown popup page (entry index →
     * per-format button states). Empty until the async probe completes, in
     * which case entries render UNKNOWN first — first paint never waits for
     * the backend. Guarded by [popupAnkiGen] against stale lookups.
     */
    private var popupAnkiStates: Map<Int, List<AnkiButtonState>> = emptyMap()
    private var popupAnkiJob: Job? = null
    private var popupAnkiGen = 0

    private var sideTabVisibleBeforeCapture = false
    private var pendingRect: Rect? = null

    /**
     * Results behind the currently shown popup page (plus the query they were
     * looked up from). Powers the Anki add flow; refreshed by every
     * [buildResultsHtml] call since all popup pages go through it.
     */
    private var popupResults: List<LookupResult> = emptyList()
    private var popupQuery: String = ""

    private val ocrScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val app get() = application as MangaJishoApp

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
        if (prefs().getBoolean(KEY_SIDE_TAB, false)) {
            showSideTab()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeSideTab()
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissToast()
        ocrScope.cancel()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeSideTab()
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissToast()
        ocrScope.cancel()
        instance = null
        super.onDestroy()
    }

    fun setSideTabVisible(visible: Boolean) {
        if (visible) showSideTab() else removeSideTab()
    }

    fun showSelectionOverlay() {
        if (selectionOverlayView != null) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val view = SelectionOverlayView(this)
        view.onCancel = {
            dismissSelectionOverlay()
        }
        view.onConfirm = { rect ->
            runOcrLookup(rect)
        }

        try {
            windowManager.addView(view, params)
            selectionOverlayView = view
            selectionOverlayParams = params
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    /**
     * End-to-end on-screen OCR flow: hide our overlays so they aren't captured,
     * grab a screen frame (accessibility screenshot on API 30+, MediaProjection
     * fallback on older versions), crop to the selection, run OCR, look the text
     * up in the dictionaries and show the result in the floating popup.
     */
    private fun runOcrLookup(rect: Rect) {
        if (pendingRect != null) return
        pendingRect = Rect(rect)
        dismissSelectionOverlay()
        hideForCapture()

        ocrScope.launch {
            try {
                val frame = captureScreenFrame()
                restoreSideTab()
                if (frame == null) {
                    toast("Could not capture the screen")
                    return@launch
                }

                val anchor = pendingRect
                val crop = anchor?.let { cropToRect(frame, it) }
                if (crop == null) {
                    frame.recycle()
                    toast("Invalid selection")
                    return@launch
                }

                val text = runCatching { app.ocrEngine.recognizeText(crop) }
                    .getOrElse {
                        Log.e(TAG, "OCR failed", it)
                        frame.recycle()
                        crop.recycle()
                        toast("OCR failed: ${it.message ?: "unknown error"}")
                        return@launch
                    }
                frame.recycle()
                crop.recycle()

                if (text.isBlank()) {
                    toast("No text recognized")
                    return@launch
                }
                Log.i(TAG, "OCR result: $text")

                // Start the lookup at the first character that can begin a word:
                // hoshidicts only matches prefixes of the string it is given, so
                // leading punctuation/quotes would otherwise block every match.
                val start = JapaneseText.firstJapaneseIndex(text)
                val page = buildResultsHtml(text.substring(start))
                showDictionaryPopup(text, page, start, anchor)
            } catch (e: Throwable) {
                Log.e(TAG, "OCR lookup failed", e)
                toast("OCR lookup failed: ${e.message ?: "unknown error"}")
                restoreSideTab()
            } finally {
                pendingRect = null
            }
        }
    }

    /**
     * Captures the current screen. Prefers the accessibility screenshot API
     * (Android 11+, no user prompt) and falls back to the MediaProjection-based
     * capture service (which shows the one-time "share screen" consent) only on
     * older devices or when the screenshot API is unavailable.
     */
    private suspend fun captureScreenFrame(): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Let the hidden overlay windows leave the display before grabbing.
            delay(HIDE_SETTLE_MS)
            val shot = runCatching { takeScreenshotCompat() }.getOrNull()
            if (shot != null) return shot
            Log.w(TAG, "Accessibility screenshot failed; falling back to MediaProjection")
        }

        if (!ScreenCaptureService.isReady) {
            CapturePermissionActivity.launch(this@SideTabAccessibilityService)
            val granted = ScreenCaptureService.awaitReady(PERMISSION_TIMEOUT_MS)
            if (!granted) {
                toast("Screen capture permission is required for OCR")
                return null
            }
            // Let the consent dialog finish animating out before capturing.
            delay(400)
        }

        ScreenCaptureService.markFrameBoundary()
        return ScreenCaptureService.captureFrame()
    }

    // Only reachable on API 30+ (guarded by captureScreenFrame).
    @SuppressLint("NewApi")
    private suspend fun takeScreenshotCompat(): Bitmap? = suspendCancellableCoroutine { cont ->
        takeScreenshot(
            android.view.Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    try {
                        cont.resume(hardwareBufferToBitmap(buffer, screenshot.colorSpace))
                    } finally {
                        buffer.close()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "takeScreenshot failed with code $errorCode")
                    cont.resume(null)
                }
            }
        )
    }

    @SuppressLint("NewApi")
    private fun hardwareBufferToBitmap(buffer: android.hardware.HardwareBuffer, colorSpace: android.graphics.ColorSpace?): Bitmap? {
        val wrapped = Bitmap.wrapHardwareBuffer(buffer, colorSpace) ?: return null
        // Copy into a software bitmap so the hardware buffer can be freed and the
        // result is usable by software-only rendering (Canvas/OCR).
        return wrapped.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Hides the side tab + popup so they never appear in the captured frame. */
    private fun hideForCapture() {
        sideTabVisibleBeforeCapture = sideTabView != null
        removeSideTab()
        dismissDictionaryPopup()
    }

    private fun restoreSideTab() {
        if (sideTabVisibleBeforeCapture) {
            showSideTab()
        }
    }

    private fun cropToRect(frame: Bitmap, rect: Rect): Bitmap {
        val w = frame.width
        val h = frame.height
        val left = rect.left.coerceIn(0, w - 1)
        val top = rect.top.coerceIn(0, h - 1)
        val right = rect.right.coerceIn(left + 1, w)
        val bottom = rect.bottom.coerceIn(top + 1, h)
        return Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
    }

    /**
     * A rendered result page plus the length (in characters) of the longest
     * matched word at the start of the looked-up text. hoshidicts returns
     * results sorted longest-match-first, so the first result's `matched` is
     * the span the popup highlights — Yomitan's `originalTextLength`.
     */
    private data class LookupPage(val html: String, val matchedLength: Int)

    private suspend fun buildResultsHtml(text: String): LookupPage = withContext(Dispatchers.Default) {
        val app = app
        popupQuery = text
        if (app.dictionaryManager.dictionaries.value.isEmpty()) {
            app.dictionaryManager.importFromZipDir(
                File(getExternalFilesDir(null), "dictionaries")
            )
        }
        val results = app.dictionaryManager.lookup(text)
        popupResults = results
        // Fresh lookup: UNKNOWN buttons first, then the deck probe below
        // re-renders with live states (never blocks first paint).
        popupAnkiStates = emptyMap()
        val page = renderResultsHtml(results, text)
        schedulePopupAnkiRefresh(results, text)
        page
    }

    /**
     * Deck-probe refresh for the current popup page: checks every shown entry
     * against each button's own deck, then swaps the page in place (back-stack
     * untouched, OCR field untouched). Late results from a superseded lookup
     * are dropped via [popupAnkiGen].
     */
    private fun schedulePopupAnkiRefresh(results: List<LookupResult>, text: String) {
        popupAnkiJob?.cancel()
        if (results.isEmpty() || !app.ankiManager.settings.value.enable) return
        val gen = ++popupAnkiGen
        popupAnkiJob = ocrScope.launch {
            val states = app.ankiManager.refreshDuplicateStates(
                results,
                AnkiNoteContext(fullQuery = text, sentence = text)
            )
            if (gen != popupAnkiGen || popupResults !== results || states.isEmpty()) return@launch
            popupAnkiStates = states
            val refreshed = withContext(Dispatchers.Default) {
                renderResultsHtml(results, text)
            }
            if (gen != popupAnkiGen || popupResults !== results) return@launch
            dictionaryPopupView?.replaceHtml(refreshed.html)
        }
    }

    /** Renders [results] using the latest [popupAnkiStates] (no lookup). */
    private suspend fun renderResultsHtml(results: List<LookupResult>, text: String): LookupPage {
        val app = app
        if (results.isEmpty()) {
            return LookupPage(buildFallbackHtml(text), 0)
        }
        val styles = app.dictionaryManager.getStyles()
        val ankiSettings = app.ankiManager.settings.value
        val states = popupAnkiStates
        val anki = if (ankiSettings.enable) {
            AnkiRenderContext(
                enabled = true,
                buttonsForEntry = { entryIndex ->
                    app.ankiManager.buttonsForEntry(ankiSettings.cardFormats, states[entryIndex])
                }
            )
        } else {
            null
        }
        val html = ResultPageBuilder.build(
            results,
            styles,
            app.dictionaryManager::getTag,
            app.dictionaryManager::getDictionaryMeta,
            darkMode = true,
            backgroundColor = POPUP_BG,
            mediaLoader = { dictName, path ->
                app.dictionaryManager.getMediaFile(dictName, path)
            },
            anki = anki
        )
        return LookupPage(html, results.first().matched.length)
    }

    /** Minimal page showing the OCR'd text when no dictionary matches. */
    private fun buildFallbackHtml(text: String): String {
        return """
        <!DOCTYPE html>
        <html>
        <head>
        <meta charset="utf-8"/>
        <style>
        html, body {
            margin: 0; padding: 12px;
            background: $POPUP_BG;
            color: #e8e6e3;
            font-family: -apple-system, 'Segoe UI', Roboto, 'Noto Sans JP', sans-serif;
            font-size: 14px;
        }
        .mj-ocr {
            font-size: 20px;
            margin-bottom: 12px;
            color: #b0b0b0;
        }
        </style>
        </head>
        <body>
        <div class="mj-ocr">$text</div>
        <div>No dictionary results for "$text".</div>
        </body>
        </html>
        """.trimIndent()
    }

    private fun showDictionaryPopup(
        text: String,
        page: LookupPage,
        initialAnchor: Int,
        anchor: Rect?
    ) {
        dismissDictionaryPopup()

        val style = popupStyle()
        val screenW = screenWidth()
        val screenH = screenHeight()

        val popupWidth: Int
        val popupHeight: Int
        val startX: Int
        val startY: Int

        if (style == POPUP_STYLE_BOTTOM_SHEET) {
            popupWidth = screenW
            popupHeight = (screenH * 0.65f).toInt().coerceAtLeast(dpInt(320))
            startX = 0
            startY = screenH - popupHeight
        } else {
            popupWidth = (screenW * 0.72f).toInt().coerceAtLeast(dpInt(300))
            popupHeight = (screenH * 0.6f).toInt().coerceAtLeast(dpInt(320))
            startX = ((anchor?.right ?: (screenW - popupWidth) / 2) + dpInt(8))
                .coerceIn(0, (screenW - popupWidth).coerceAtLeast(0))
            startY = (anchor?.top ?: (screenH - popupHeight) / 2)
                .coerceIn(0, (screenH - popupHeight).coerceAtLeast(0))
        }

        val params = WindowManager.LayoutParams(
            popupWidth,
            popupHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val bottomSheetBaseY = startY

        val view = DictionaryPopupView(this)
        view.setOcrText(text)
        view.setSelectionBarVisible(
            prefs().getBoolean(KEY_POPUP_SHOW_BAR, true)
        )
        view.showOcrWord(initialAnchor, page.matchedLength)
        view.onAnchorChanged = { index, remainder -> scheduleWordLookup(index, remainder) }
        view.onTextEdited = { newText -> scheduleEditedLookup(newText) }
        view.onClose = { dismissDictionaryPopup() }
        view.onBack = {
            // Local back: previous result page, or dismiss when at the first.
            if (dictionaryPopupView?.goBack() != true) {
                dismissDictionaryPopup()
            }
        }
        view.onLookupTerm = { term ->
            navigatePopupTo(term)
        }
        view.onAnkiAction = { entry, format ->
            handleAnkiAdd(entry, format)
        }
        view.onDrag = { deltaX, deltaY ->
            val baseX = popupDragBaseX ?: params.x.also { popupDragBaseX = it }
            val baseY = popupDragBaseY ?: params.y.also { popupDragBaseY = it }
            if (style == POPUP_STYLE_BOTTOM_SHEET) {
                // Pull down only; never above the base position.
                params.y = (baseY + deltaY).coerceIn(bottomSheetBaseY, screenH)
            } else {
                params.x = baseX + deltaX
                params.y = baseY + deltaY
            }
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
        view.onDragEnd = {
            if (style == POPUP_STYLE_BOTTOM_SHEET) {
                val dragged = params.y - bottomSheetBaseY
                if (dragged > popupHeight * 0.25f) {
                    dismissDictionaryPopup()
                } else {
                    params.y = bottomSheetBaseY
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                }
            }
            popupDragBaseX = null
            popupDragBaseY = null
        }
        view.loadHtml(page.html)

        try {
            windowManager.addView(view, params)
            dictionaryPopupView = view
            dictionaryPopupParams = params
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add dictionary popup", e)
        }
    }

    /**
     * Looks a word up from the start character the user picked on the OCR field.
     * The engine returns the matched span, which [DictionaryPopupView] then
     * highlights (Yomitan behaviour: the user chooses the start, the dictionary
     * chooses the end). Debounced so dragging the picker stays smooth; the
     * result replaces the current page (it is not pushed onto the back-stack).
     */
    private fun scheduleWordLookup(anchorIndex: Int, remainder: String) {
        if (remainder.isBlank()) return
        selectionLookupJob?.cancel()
        selectionLookupJob = ocrScope.launch {
            delay(SELECTION_DEBOUNCE_MS)
            try {
                val view = dictionaryPopupView ?: return@launch
                val page = buildResultsHtml(remainder)
                // Ignore a result whose anchor is no longer the picked one
                // (-1 means the text was just edited and is awaiting an anchor).
                val current = view.currentOcrAnchor()
                if (current >= 0 && current != anchorIndex) return@launch
                view.replaceHtml(page.html)
                view.showOcrWord(anchorIndex, page.matchedLength)
            } catch (e: Throwable) {
                Log.e(TAG, "Word lookup failed", e)
            }
        }
    }

    /** After an edit: re-anchor at the first word-worthy character and look up. */
    private fun scheduleEditedLookup(text: String) {
        val start = JapaneseText.firstJapaneseIndex(text)
        scheduleWordLookup(start, text.substring(start))
    }

    /**
     * Runs the Anki add flow for an add-button tap in the popup WebView.
     * Feedback is a toast (mirrors the Search tab). A successful add proves
     * presence, so the button flips to ADDED immediately (same page,
     * back-stack untouched) instead of waiting for the next probe.
     */
    private fun handleAnkiAdd(entryIndex: Int, formatIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        val query = popupQuery
        ocrScope.launch {
            try {
                val result = app.ankiManager.addEntry(
                    entry,
                    formatIndex,
                    AnkiNoteContext(fullQuery = query, sentence = query)
                )
                val message = when (result) {
                    is AnkiAddResult.Added -> "Added to Anki"
                    is AnkiAddResult.AddedDuplicate -> "Added duplicate to Anki"
                    is AnkiAddResult.Overwritten -> "Overwrote Anki note"
                    AnkiAddResult.DuplicatePrevented -> "Already in Anki"
                    is AnkiAddResult.Error -> result.message
                }
                when (result) {
                    is AnkiAddResult.Added,
                    is AnkiAddResult.AddedDuplicate,
                    is AnkiAddResult.Overwritten,
                    AnkiAddResult.DuplicatePrevented -> flipPopupToAdded(entryIndex, formatIndex, entry)
                    is AnkiAddResult.Error -> Unit
                }
                toast(message)
            } catch (e: Throwable) {
                Log.e(TAG, "Anki add failed", e)
                toast("Anki add failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Marks one popup button ADDED after its note proved present. */
    private suspend fun flipPopupToAdded(
        entryIndex: Int,
        formatIndex: Int,
        entry: LookupResult
    ) = withContext(Dispatchers.Default) {
        if (popupResults.getOrNull(entryIndex) !== entry) return@withContext
        val (mode, anyway) = AnkiDuplicateChecker.presentModes(
            app.ankiManager.settings.value.duplicateBehavior
        )
        val cells = popupAnkiStates[entryIndex].orEmpty().toMutableList()
        val cell = AnkiButtonState(formatIndex, mode, false, anyway)
        val at = cells.indexOfFirst { it.formatIndex == formatIndex }
        if (at >= 0) cells[at] = cell else cells.add(cell)
        popupAnkiStates = popupAnkiStates + (entryIndex to cells)
        val results = popupResults
        if (results.getOrNull(entryIndex) !== entry) return@withContext
        dictionaryPopupView?.replaceHtml(renderResultsHtml(results, popupQuery).html)
    }

    /**
     * Follows an internal dictionary link ("see also") inside the open popup:
     * looks the term up and pushes the new result page onto the popup's local
     * back-stack (the top-left back button pops it).
     */
    private fun navigatePopupTo(term: String) {        val view = dictionaryPopupView ?: return
        ocrScope.launch {
            try {
                val page = buildResultsHtml(term)
                view.loadHtml(page.html)
            } catch (e: Throwable) {
                Log.e(TAG, "Popup lookup failed", e)
            }
        }
    }

    private fun dismissDictionaryPopup() {
        selectionLookupJob?.cancel()
        selectionLookupJob = null
        popupAnkiJob?.cancel()
        popupAnkiJob = null
        popupAnkiGen++
        popupAnkiStates = emptyMap()
        dictionaryPopupView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
            view.destroy()
        }
        dictionaryPopupView = null
        dictionaryPopupParams = null
    }

    private fun dismissSelectionOverlay() {
        selectionOverlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        selectionOverlayView = null
        selectionOverlayParams = null
    }

    private fun prefs() =
        getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private fun showSideTab() {
        if (sideTabView != null) return

        val density = resources.displayMetrics.density
        val prefs = prefs()
        val tabSize = (prefs.getInt(KEY_SIDE_TAB_SIZE, SideTabView.SIZE_DP) * density).toInt()
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()

        val onRightEdge = prefs.getBoolean(KEY_SIDE_TAB_EDGE, true)
        val yFraction = prefs.getFloat(KEY_SIDE_TAB_Y, 0.5f)

        val params = WindowManager.LayoutParams(
            tabSize,
            tabSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = edgeX(onRightEdge, screenWidth, tabSize)
            y = ((screenHeight - tabSize) * yFraction).toInt()
        }

        val view = SideTabView(this)
        view.setEdge(onRightEdge)
        view.onTap = {
            showSelectionOverlay()
        }
        view.onDrag = { deltaX, deltaY ->
            val baseX = dragBaseX ?: params.x.also { dragBaseX = it }
            val baseY = dragBaseY ?: params.y.also { dragBaseY = it }
            params.x = baseX + deltaX
            params.y = baseY + deltaY
            windowManager.updateViewLayout(view, params)
        }
        view.onDragEnd = {
            dragBaseX = null
            dragBaseY = null
            snapToEdge(params, screenWidth, screenHeight, tabSize)
        }

        try {
            windowManager.addView(view, params)
            sideTabView = view
            sideTabParams = params
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    private fun snapToEdge(
        params: WindowManager.LayoutParams,
        screenWidth: Int,
        screenHeight: Int,
        tabSize: Int
    ) {
        val centerX = params.x + tabSize / 2
        val onRightEdge = centerX >= screenWidth / 2
        val y = params.y.coerceIn(0, screenHeight - tabSize)

        params.x = edgeX(onRightEdge, screenWidth, tabSize)
        params.y = y

        val maxY = (screenHeight - tabSize).coerceAtLeast(1)
        prefs().edit()
            .putBoolean(KEY_SIDE_TAB_EDGE, onRightEdge)
            .putFloat(KEY_SIDE_TAB_Y, y.toFloat() / maxY)
            .apply()

        sideTabView?.let { view ->
            view.setEdge(onRightEdge)
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun edgeX(onRightEdge: Boolean, screenWidth: Int, tabSize: Int): Int {
        // Parked flush against the edge; the edge-facing side stays flat.
        return if (onRightEdge) screenWidth - tabSize else 0
    }

    private fun removeSideTab() {
        sideTabView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        sideTabView = null
        sideTabParams = null
        dragBaseX = null
        dragBaseY = null
    }

    private fun screenWidth(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.width
        }
    }

    private fun screenHeight(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.height
        }
    }

    private fun dpInt(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun popupStyle(): String =
        prefs().getString(KEY_POPUP_STYLE, POPUP_STYLE_FLOATING) ?: POPUP_STYLE_FLOATING

    /**
     * Service feedback via our own always-on-top chip. System toasts are
     * suppressed once the app is backgrounded — exactly when the overlay is
     * in use (e.g. the Anki add confirmation from the popup) — so they never
     * reach the screen there. Falls back to a system toast if the window
     * itself fails.
     */
    private fun toast(message: String) {
        mainHandler.post {
            try {
                val existing = toastView
                if (existing == null) {
                    val created = ToastOverlayView(this)
                    toastParams = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                        y = dpInt(ToastOverlayView.BOTTOM_OFFSET_DP)
                    }
                    toastView = created
                    windowManager.addView(created, toastParams)
                    created.show(message)
                } else {
                    existing.show(message)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Toast overlay failed", e)
                runCatching { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun dismissToast() {
        try {
            toastView?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        toastView = null
        toastParams = null
    }

    companion object {
        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_SIDE_TAB = "side_tab_enabled"
        const val KEY_SIDE_TAB_EDGE = "side_tab_edge"
        const val KEY_SIDE_TAB_Y = "side_tab_y"
        const val KEY_SIDE_TAB_SIZE = "side_tab_size_dp"
        const val KEY_POPUP_STYLE = "popup_style"
        const val KEY_POPUP_SHOW_BAR = "popup_show_selection_bar"
        const val POPUP_STYLE_FLOATING = "floating"
        const val POPUP_STYLE_BOTTOM_SHEET = "bottom_sheet"

        private const val POPUP_BG = "#1E1E1E"
        private const val PERMISSION_TIMEOUT_MS = 20_000L
        private const val HIDE_SETTLE_MS = 150L
        private const val SELECTION_DEBOUNCE_MS = 220L
        private const val TAG = "SideTabAccessibilityService"

        var instance: SideTabAccessibilityService? = null
            private set

        fun isEnabled(context: android.content.Context): Boolean {
            val expectedComponent = android.content.ComponentName(
                context,
                SideTabAccessibilityService::class.java
            )
            val enabledServices = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = android.text.TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentName = splitter.next()
                if (android.content.ComponentName.unflattenFromString(componentName) == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}