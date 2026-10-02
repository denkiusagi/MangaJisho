package com.du.mangajisho.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.util.ArrayDeque
import kotlin.math.abs
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.anki.AnkiAddResult
import com.du.mangajisho.anki.AnkiButtonState
import com.du.mangajisho.anki.AnkiDuplicateChecker
import com.du.mangajisho.anki.ButtonMode
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.AnkiRenderContext
import com.du.mangajisho.anki.ScreenshotUpload
import com.du.mangajisho.anki.cropToScreenshot
import com.du.mangajisho.anki.encodeScreenshot
import com.du.mangajisho.audio.AudioManager
import com.du.mangajisho.capture.CapturePermissionActivity
import com.du.mangajisho.capture.ScreenCaptureService
import com.du.mangajisho.dictionary.JapaneseText
import com.du.mangajisho.dictionary.ResultPageBuilder
import com.du.mangajisho.ocr.OcrResult
import de.manhhao.hoshi.LookupResult
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    /**
     * True while a selection session is active but its overlay is detached
     * (hidden via the side-tab eye toggle so the user can adjust the screen
     * underneath). The view reference is kept so it can be re-attached.
     */
    private var selectionOverlayHidden = false
    /**
     * On-screen origin of the selection overlay window. Accessibility overlay
     * windows are inset by the display cutout even with FLAG_LAYOUT_IN_SCREEN,
     * so the view-local selection rect is shifted from the full-screen
     * screenshot's coordinates by this amount; crops must compensate.
     */
    private var selectionOverlayOffsetX = 0
    private var selectionOverlayOffsetY = 0
    private var dictionaryPopupView: DictionaryPopupView? = null
    private var dictionaryPopupParams: WindowManager.LayoutParams? = null
    private var popupDragBaseX: Int? = null
    private var popupDragBaseY: Int? = null
    private var selectionLookupJob: Job? = null
    private var toastView: ToastOverlayView? = null
    private var toastParams: WindowManager.LayoutParams? = null
    /**
     * Debug-only window inspector state (floating DBG button + bottom sheet).
     * All null/empty unless a debuggable build has Settings → Debug →
     * inspector enabled — zero effect on production behavior otherwise.
     */
    private var debugFabView: android.widget.Button? = null
    private var debugFabParams: WindowManager.LayoutParams? = null
    private var debugSheetRoot: View? = null
    private var debugSheetParams: WindowManager.LayoutParams? = null
    private var debugSheet: DebugInspectorViews.Sheet? = null
    private val debugEvents = ArrayDeque<DebugWindowInfo.EventSummary>()
    private var debugVisibleBeforeCapture = false
    /**
     * Last deck-probe result for the shown popup page (entry index →
     * per-format button states). Empty until the async probe completes, in
     * which case entries render UNKNOWN first — first paint never waits for
     * the backend. Guarded by [popupAnkiGen] against stale lookups.
     */
    private var popupAnkiStates: Map<Int, List<AnkiButtonState>> = emptyMap()
    private var popupAnkiJob: Job? = null
    private var popupAnkiGen = 0

    /** Per-entry audio playback states for the shown popup page. */
    private var popupAudioStates: Map<Int, com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState> =
        emptyMap()

    private var sideTabVisibleBeforeCapture = false
    private var pendingRect: Rect? = null
    /**
     * In-flight Anki screenshot flow (popup add with the screenshot prompt):
     * the entry/format being added plus the background audio download started
     * when the selection overlay opened. Non-null from overlay open until the
     * region is confirmed or cancelled; [runOcrLookup] refuses to start while
     * it is set so the two captures never interleave.
     */
    private var pendingAnkiScreenshot: PendingPopupScreenshot? = null
    /**
     * True while the popup is detached for a screenshot capture (hidden via
     * [hideOverlaysForScreenshotCapture], never destroyed). The view reference
     * is kept so it can be re-attached by
     * [restoreOverlaysAfterScreenshotCapture].
     */
    private var popupHiddenForScreenshot = false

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
        // Debug-only: floating window-inspector button (no-op unless a
        // debuggable build has it enabled in Settings → Debug).
        if (isDebugInspectorOn()) {
            showDebugFab()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Debug-only event log for the window inspector. Production path is
        // untouched: with the inspector off this stays an empty stub.
        if (event == null || !isDebugInspectorOn()) return
        synchronized(debugEvents) {
            debugEvents.addLast(DebugWindowInfo.summarize(event))
            while (debugEvents.size > 10) debugEvents.removeFirst()
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeSideTab()
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissToast()
        removeDebugFab()
        dismissDebugSheet()
        ocrScope.cancel()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeSideTab()
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissToast()
        removeDebugFab()
        dismissDebugSheet()
        ocrScope.cancel()
        instance = null
        super.onDestroy()
    }

    fun setSideTabVisible(visible: Boolean) {
        if (visible) showSideTab() else removeSideTab()
    }

    fun showSelectionOverlay(
        onConfirm: (Rect) -> Unit = ::runOcrLookup,
        onCancel: (() -> Unit)? = null
    ) {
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
        view.showConfirmButton =
            prefs().getBoolean(KEY_SELECTION_SHOW_CONFIRM, true)
        view.tapOutsideToClose =
            prefs().getBoolean(KEY_SELECTION_TAP_OUTSIDE_CLOSE, false)
        view.onCancel = {
            (onCancel ?: { dismissSelectionOverlay() }).invoke()
        }
        view.onConfirm = { rect ->
            // The overlay window is inset by the display cutout (even with
            // FLAG_LAYOUT_IN_SCREEN), so its local coordinates are shifted from
            // the full-screen screenshot's by the window's on-screen origin.
            // Record that offset so the crop can be aligned to the screenshot;
            // the popup keeps using view-local coords (its own window has the
            // same inset, so it lines up with the selection).
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            selectionOverlayOffsetX = location[0]
            selectionOverlayOffsetY = location[1]
            onConfirm(rect)
        }

        try {
            windowManager.addView(view, params)
            selectionOverlayView = view
            selectionOverlayParams = params
            selectionOverlayHidden = false
            // The selection overlay is added after the side tab, so it would
            // cover it: re-add the tab so it layers on top and becomes the
            // hide/re-show toggle for this session.
            bringSideTabToFront()
            sideTabView?.setMode(SideTabView.Mode.EYE_OFF)
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    /** Side-tab tap: hide/re-show toggle during a selection session. */
    private fun handleSideTabTap() {
        if (selectionOverlayView != null || selectionOverlayHidden) {
            toggleSelectionOverlay()
        } else {
            showSelectionOverlay()
        }
    }

    /**
     * Detaches the selection overlay so the user can interact with the screen
     * underneath (scroll, switch content), keeping the session alive; tapping
     * the tab again re-attaches it to resume selecting. The tab glyph mirrors
     * the state: crossed eye while visible, open eye while hidden.
     */
    private fun toggleSelectionOverlay() {
        val view = selectionOverlayView
        val params = selectionOverlayParams
        if (view != null && params != null && !selectionOverlayHidden) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
            selectionOverlayHidden = true
            sideTabView?.setMode(SideTabView.Mode.EYE)
        } else if (view != null && params != null && selectionOverlayHidden) {
            try {
                windowManager.addView(view, params)
                selectionOverlayHidden = false
                bringSideTabToFront()
                sideTabView?.setMode(SideTabView.Mode.EYE_OFF)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Re-adds the side tab with its current params so it layers above the
     * full-screen selection overlay (same-type windows stack in add order).
     * Position is preserved; an in-progress drag is dropped.
     */
    private fun bringSideTabToFront() {
        val view = sideTabView ?: return
        val params = sideTabParams ?: return
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
            return
        }
        dragBaseX = null
        dragBaseY = null
        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
            sideTabView = null
            sideTabParams = null
        }
    }

    /**
     * End-to-end on-screen OCR flow: hide our overlays so they aren't captured,
     * grab a screen frame (accessibility screenshot on API 30+, MediaProjection
     * fallback on older versions), crop to the selection, run OCR, look the text
     * up in the dictionaries and show the result in the floating popup.
     */
    private fun runOcrLookup(rect: Rect) {
        if (pendingRect != null || pendingAnkiScreenshot != null) return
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
                val crop = anchor?.let { cropToRect(frame, selectionToFrameRect(it)) }
                if (crop == null) {
                    frame.recycle()
                    toast("Invalid selection")
                    return@launch
                }

                val result = runCatching { app.ocrEngineManager.recognizeText(crop) }
                    .getOrElse {
                        Log.e(TAG, "OCR failed", it)
                        frame.recycle()
                        crop.recycle()
                        toast("OCR failed: ${it.message ?: "unknown error"}")
                        return@launch
                    }
                frame.recycle()
                crop.recycle()

                val text = when (result) {
                    is OcrResult.DetectionEmpty -> {
                        toast("No text detected in the selection")
                        return@launch
                    }
                    is OcrResult.EngineEmpty -> {
                        toast("${result.engineName} found no text")
                        return@launch
                    }
                    is OcrResult.Success -> result.text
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
        // Debug-only: keep the inspector out of captures too (null-safe no-op
        // when the inspector is off, so production behavior is unchanged).
        debugVisibleBeforeCapture = debugFabView != null || debugSheetRoot != null
        removeDebugFab()
        dismissDebugSheet()
    }

    private fun restoreSideTab() {
        if (sideTabVisibleBeforeCapture) {
            showSideTab()
        }
        if (debugVisibleBeforeCapture) {
            showDebugFab()
        }
    }

    /**
     * Hides the side tab + popup for a screenshot capture WITHOUT destroying
     * the popup (unlike [hideForCapture], which dismisses it): the popup page
     * behind the in-flight Anki add must survive the capture.
     */
    private fun hideOverlaysForScreenshotCapture() {
        sideTabVisibleBeforeCapture = sideTabView != null
        removeSideTab()
        val popup = dictionaryPopupView
        val params = dictionaryPopupParams
        if (popup != null && params != null && !popupHiddenForScreenshot) {
            try {
                windowManager.removeView(popup)
            } catch (_: Exception) {
            }
            popupHiddenForScreenshot = true
        }
        debugVisibleBeforeCapture = debugFabView != null || debugSheetRoot != null
        removeDebugFab()
        dismissDebugSheet()
    }

    /** Re-attaches what [hideOverlaysForScreenshotCapture] detached. */
    private fun restoreOverlaysAfterScreenshotCapture() {
        if (sideTabVisibleBeforeCapture) {
            showSideTab()
        }
        if (debugVisibleBeforeCapture) {
            showDebugFab()
        }
        if (popupHiddenForScreenshot) {
            popupHiddenForScreenshot = false
            val popup = dictionaryPopupView
            val params = dictionaryPopupParams
            if (popup != null && params != null) {
                try {
                    windowManager.addView(popup, params)
                } catch (_: Exception) {
                    // The window is gone; leave the popup dismissed.
                    dictionaryPopupView = null
                    dictionaryPopupParams = null
                }
            }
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
     * Shifts a selection-overlay-local rect into full-screen screenshot
     * coordinates. The overlay window is inset by the display cutout, so its
     * (0,0) is below the screenshot's; without this the crop lands too high and
     * clips the lower part of the selection.
     */
    private fun selectionToFrameRect(rect: Rect): Rect =
        Rect(rect).apply { offset(selectionOverlayOffsetX, selectionOverlayOffsetY) }

    /**
     * A rendered result page plus the length (in characters) of the longest
     * matched word at the start of the looked-up text. hoshidicts returns
     * results sorted longest-match-first, so the first result's `matched` is
     * the span the popup highlights — Yomitan's `originalTextLength`.
     */
    private data class LookupPage(val html: String, val matchedLength: Int)

    /**
     * In-flight popup screenshot add: the tapped entry/format, the pre-tap
     * button state to restore on cancel/failure, the query for the note
     * context, and the audio download racing the selection UI.
     */
    private data class PendingPopupScreenshot(
        val entry: LookupResult,
        val entryIndex: Int,
        val formatIndex: Int,
        val prior: AnkiButtonState?,
        val query: String,
        val audio: Deferred<AudioManager.AnkiAudio?>
    )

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
        popupAudioStates = emptyMap()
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
            dictionaryPopupView?.replaceHtml(refreshed.html, preserveScroll = true)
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
            anki = anki,
            audioEnabled = true,
            audioDebug = true,
            audioStates = popupAudioStates,
            scriptsAllowed = app.dictionaryManager::isScriptsAllowed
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
        view.onAudioAction = { entry ->
            handleAudioPlay(entry)
        }
        view.onAudioDebugOpen = { entry ->
            showAudioDebug(entry)
        }
        view.onAudioDebugPlay = { entry, sourceId, index ->
            handleAudioDebugPlay(entry, sourceId, index)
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
     * Runs the Anki add flow for an add-button tap in the popup WebView. When
     * the screenshot prompt is enabled for the popup (and the tapped format
     * uses `{screenshot}`), the selection overlay opens first and the card is
     * created after the region is picked; otherwise the add goes through
     * directly. The button is patched in place through our own page scripts
     * (throbber → final icon, no reload, no scroll jump); failures restore
     * the previous state. Feedback is a toast (mirrors the Search tab). A
     * successful add proves presence, so the button flips to ADDED immediately
     * (same page, back-stack untouched) instead of waiting for the next probe.
     */
    private fun handleAnkiAdd(entryIndex: Int, formatIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        val formats = app.ankiManager.settings.value.cardFormats
        val format = formats.getOrNull(formatIndex) ?: return
        val prior = popupAnkiStates[entryIndex]?.firstOrNull { it.formatIndex == formatIndex }
        if (app.ankiManager.shouldPromptScreenshot(format, inApp = false)) {
            startPopupScreenshotFlow(entry, entryIndex, formatIndex, prior)
            return
        }
        val query = popupQuery
        ocrScope.launch {
            patchPopupAnki(entry, entryIndex, com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                formatIndex,
                AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
                format.name,
                format.icon,
                addAnyway = null
            ))
            try {
                val result = app.ankiManager.addEntry(
                    entry,
                    formatIndex,
                    AnkiNoteContext(fullQuery = query, sentence = query)
                )
                completePopupAnkiAdd(entry, entryIndex, formatIndex, format, prior, result)
            } catch (e: Throwable) {
                Log.e(TAG, "Anki add failed", e)
                patchPopupAnki(entry, entryIndex, com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                    formatIndex,
                    prior ?: AnkiButtonState(formatIndex, ButtonMode.UNKNOWN, false, null),
                    format.name,
                    format.icon,
                    addAnyway = prior?.addAnyway
                ))
                toast("Anki add failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Shared tail of [handleAnkiAdd] and the screenshot flow: flip/patch + toast. */
    private fun completePopupAnkiAdd(
        entry: LookupResult,
        entryIndex: Int,
        formatIndex: Int,
        format: com.du.mangajisho.anki.AnkiCardFormat,
        prior: AnkiButtonState?,
        result: AnkiAddResult
    ) {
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
            AnkiAddResult.DuplicatePrevented -> {
                if (popupResults.getOrNull(entryIndex) !== entry) return
                val (mode, anyway) = AnkiDuplicateChecker.presentModes(
                    app.ankiManager.settings.value.duplicateBehavior
                )
                putPopupAnki(entryIndex, com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                    formatIndex,
                    AnkiButtonState(formatIndex, mode, false, anyway),
                    format.name,
                    format.icon,
                    addAnyway = anyway
                ))
            }
            is AnkiAddResult.Error -> {
                val restored = if (prior != null) {
                    com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                        formatIndex, prior, format.name, format.icon,
                        addAnyway = prior.addAnyway
                    )
                } else {
                    com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                        formatIndex,
                        AnkiButtonState(formatIndex, ButtonMode.UNKNOWN, false, null),
                        format.name,
                        format.icon,
                        addAnyway = null
                    )
                }
                patchPopupAnki(entry, entryIndex, restored)
            }
        }
        toast(message)
    }

    /**
     * Screenshot add flow: opens the OCR selection overlay so the user can
     * pick the `{screenshot}` region, while the pronunciation audio downloads
     * in the background. The card is created once the region is confirmed and
     * the audio has resolved (a miss/failed download still creates the card —
     * flagged in feedback, like a missing recording elsewhere).
     */
    private fun startPopupScreenshotFlow(
        entry: LookupResult,
        entryIndex: Int,
        formatIndex: Int,
        prior: AnkiButtonState?
    ) {
        if (pendingAnkiScreenshot != null || pendingRect != null) {
            toast("Finish the current action first")
            return
        }
        val format = app.ankiManager.settings.value.cardFormats.getOrNull(formatIndex) ?: return
        patchPopupAnki(entry, entryIndex, com.du.mangajisho.anki.AnkiButtonRenderer.Button(
            formatIndex,
            AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
            format.name,
            format.icon,
            addAnyway = null
        ))
        val audio = ocrScope.async { app.ankiManager.fetchAnkiAudio(entry) }
        pendingAnkiScreenshot = PendingPopupScreenshot(
            entry, entryIndex, formatIndex, prior, popupQuery, audio
        )
        showSelectionOverlay(
            onConfirm = ::finishPopupScreenshotFlow,
            onCancel = ::cancelPopupScreenshotFlow
        )
    }

    /** Selection cancelled: drop the flow, restore the pre-tap button, stay silent. */
    private fun cancelPopupScreenshotFlow() {
        val pending = pendingAnkiScreenshot
        pendingAnkiScreenshot = null
        pending?.audio?.cancel()
        dismissSelectionOverlay()
        if (pending != null) {
            val format = app.ankiManager.settings.value.cardFormats
                .getOrNull(pending.formatIndex) ?: return
            val restored = if (pending.prior != null) {
                com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                    pending.formatIndex, pending.prior, format.name, format.icon,
                    addAnyway = pending.prior.addAnyway
                )
            } else {
                com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                    pending.formatIndex,
                    AnkiButtonState(pending.formatIndex, ButtonMode.UNKNOWN, false, null),
                    format.name,
                    format.icon,
                    addAnyway = null
                )
            }
            patchPopupAnki(pending.entry, pending.entryIndex, restored)
        }
    }

    /** Region confirmed: capture, crop, encode, then create the card with audio+screenshot. */
    private fun finishPopupScreenshotFlow(rect: Rect) {
        val pending = pendingAnkiScreenshot
        pendingAnkiScreenshot = null
        if (pending == null) {
            dismissSelectionOverlay()
            return
        }
        dismissSelectionOverlay()
        hideOverlaysForScreenshotCapture()
        ocrScope.launch {
            var upload: ScreenshotUpload? = null
            try {
                val frame = captureScreenFrame()
                if (frame != null) {
                    val crop = cropToScreenshot(frame, selectionToFrameRect(rect))
                    frame.recycle()
                    if (crop != null) {
                        val screenshotSettings = app.ankiManager.settings.value
                        upload = encodeScreenshot(
                            crop,
                            screenshotSettings.screenshotFormat,
                            screenshotSettings.screenshotQuality
                        )
                        crop.recycle()
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Screenshot capture failed", e)
            } finally {
                restoreOverlaysAfterScreenshotCapture()
            }
            try {
                // The audio download ran during the selection UI; awaiting it
                // here only blocks when it outlasted the capture.
                val audio = runCatching { pending.audio.await() }.getOrNull()
                val format = app.ankiManager.settings.value.cardFormats
                    .getOrNull(pending.formatIndex) ?: return@launch
                val result = app.ankiManager.addEntry(
                    pending.entry,
                    pending.formatIndex,
                    AnkiNoteContext(fullQuery = pending.query, sentence = pending.query),
                    prefetchedAudio = audio,
                    screenshot = upload
                )
                completePopupAnkiAdd(
                    pending.entry, pending.entryIndex, pending.formatIndex,
                    format, pending.prior, result
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Anki add failed", e)
                val format = app.ankiManager.settings.value.cardFormats
                    .getOrNull(pending.formatIndex)
                if (format != null) {
                    patchPopupAnki(pending.entry, pending.entryIndex,
                        com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                            pending.formatIndex,
                            pending.prior ?: AnkiButtonState(pending.formatIndex, ButtonMode.UNKNOWN, false, null),
                            format.name,
                            format.icon,
                            addAnyway = pending.prior?.addAnyway
                        ))
                }
                toast("Anki add failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Puts one popup button cell (state map) and patches it in place. */
    private fun putPopupAnki(
        entryIndex: Int,
        button: com.du.mangajisho.anki.AnkiButtonRenderer.Button
    ) {
        val cells = popupAnkiStates[entryIndex].orEmpty().toMutableList()
        val cell = AnkiButtonState(button.formatIndex, button.state.mode, false, button.state.addAnyway)
        val at = cells.indexOfFirst { it.formatIndex == button.formatIndex }
        if (at >= 0) cells[at] = cell else cells.add(cell)
        popupAnkiStates = popupAnkiStates + (entryIndex to cells)
        dictionaryPopupView?.patchAnkiButton(
            entryIndex, button.formatIndex,
            com.du.mangajisho.anki.AnkiButtonRenderer.renderButton(entryIndex, button)
        )
    }

    /** Patches one popup button in place (identity-guarded, no reload). */
    private fun patchPopupAnki(
        entry: LookupResult,
        entryIndex: Int,
        button: com.du.mangajisho.anki.AnkiButtonRenderer.Button
    ) {
        if (popupResults.getOrNull(entryIndex) !== entry) return
        putPopupAnki(entryIndex, button)
    }

    /**
     * Plays an entry's pronunciation audio for a play-button tap in the popup
     * WebView. The button is patched in place (throbber → speaker/crossed
     * speaker, no reload, no scroll jump); the next tap retries. Failures
     * surface as an overlay toast (system toasts are suppressed while the app
     * is backgrounded).
     */
    private fun handleAudioPlay(entryIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        val expression = entry.term.expression.ifEmpty { entry.matched }
        val reading = entry.term.reading.ifEmpty { expression }
        ocrScope.launch {
            try {
                setPopupAudioState(
                    entry, entryIndex,
                    com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState.LOADING
                )
                val ok = app.audioManager.play(expression, reading)
                setPopupAudioState(
                    entry, entryIndex,
                    if (ok) {
                        com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState.IDLE
                    } else {
                        toast(app.audioManager.lastError.value ?: "No audio found")
                        app.audioManager.clearError()
                        com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState.ERROR
                    }
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Audio play failed", e)
                setPopupAudioState(
                    entry, entryIndex,
                    com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState.ERROR
                )
                toast("Audio failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Updates one popup entry's audio state and patches its button in place. */
    private fun setPopupAudioState(
        entry: LookupResult,
        entryIndex: Int,
        state: com.du.mangajisho.audio.AudioButtonRenderer.AudioPlayState
    ) {
        if (popupResults.getOrNull(entryIndex) !== entry) return
        popupAudioStates = popupAudioStates + (entryIndex to state)
        dictionaryPopupView?.patchAudioButton(
            entryIndex,
            com.du.mangajisho.audio.AudioButtonRenderer.renderButton(entryIndex, state)
        )
    }

    /**
     * Shows the per-source audio debug view for a popup entry (pushed onto
     * the popup back-stack; header back returns to the results).
     */
    private fun showAudioDebug(entryIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        ocrScope.launch {
            try {
                val expression = entry.term.expression.ifEmpty { entry.matched }
                val reading = entry.term.reading.ifEmpty { expression }
                val debugSources = withContext(Dispatchers.Default) {
                    app.audioManager.sources.value.map { state ->
                        app.audioManager.getAudioInfosDetailed(expression, reading, state.type).fold(
                            onSuccess = { infos ->
                                com.du.mangajisho.audio.AudioDebugPageBuilder.DebugSource(
                                    state.type, state.enabled, infos, null
                                )
                            },
                            onFailure = { e ->
                                com.du.mangajisho.audio.AudioDebugPageBuilder.DebugSource(
                                    state.type, state.enabled, null, e.message ?: e.toString()
                                )
                            }
                        )
                    }
                }
                val html = com.du.mangajisho.audio.AudioDebugPageBuilder.build(
                    expression, reading, entryIndex, debugSources,
                    darkMode = true, backgroundColor = POPUP_BG
                )
                dictionaryPopupView?.showDebug(html)
            } catch (e: Throwable) {
                Log.e(TAG, "Audio debug failed", e)
                toast("Audio debug failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /**
     * Plays one debug-view recording for a popup entry.
     */
    private fun handleAudioDebugPlay(entryIndex: Int, sourceId: String, urlIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        val type = com.du.mangajisho.audio.AudioSourceType.fromId(sourceId) ?: return
        ocrScope.launch {
            try {
                val expression = entry.term.expression.ifEmpty { entry.matched }
                val reading = entry.term.reading.ifEmpty { expression }
                val infos = app.audioManager.getAudioInfos(expression, reading, type)
                val info = infos.getOrNull(urlIndex)
                if (info == null) {
                    toast("Recording not found")
                    return@launch
                }
                if (!app.audioManager.playInfo(info.url, type)) {
                    toast(app.audioManager.lastError.value ?: "Audio playback failed")
                    app.audioManager.clearError()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Audio debug play failed", e)
                toast("Audio failed: ${e.message ?: "unknown error"}")
            }
        }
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
        popupHiddenForScreenshot = false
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
                // Already detached (hidden via the eye toggle).
            }
        }
        selectionOverlayView = null
        selectionOverlayParams = null
        selectionOverlayHidden = false
        sideTabView?.setMode(SideTabView.Mode.OCR)
    }

    // -----------------------------------------------------------------------
    // Debug-only window inspector (floating DBG button → bottom sheet).
    // Every entry point is gated on isDebugInspectorOn(): a debuggable build
    // with Settings → Debug → inspector enabled. Release builds and the
    // inspector-off state never reach this code.
    // -----------------------------------------------------------------------

    private fun isDebuggable(): Boolean =
        (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun isDebugInspectorOn(): Boolean =
        isDebuggable() && prefs().getBoolean(KEY_DEBUG_INSPECTOR, false)

    fun setDebugInspectorVisible(visible: Boolean) {
        if (visible) {
            showDebugFab()
        } else {
            removeDebugFab()
            dismissDebugSheet()
        }
    }

    private fun showDebugFab() {
        if (debugFabView != null || !isDebuggable()) return
        val size = dpInt(DEBUG_FAB_DP)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth() - size
            y = (screenHeight() * 0.7f).toInt()
        }
        val fab = DebugInspectorViews.createFab(this)
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var baseX = 0
        var baseY = 0
        var dragging = false
        fab.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    baseX = params.x
                    baseY = params.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging &&
                        (abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop)
                    ) {
                        dragging = true
                    }
                    if (dragging) {
                        params.x = baseX + (ev.rawX - downX).toInt()
                        params.y = baseY + (ev.rawY - downY).toInt()
                        runCatching { windowManager.updateViewLayout(fab, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) showDebugSheet()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        try {
            windowManager.addView(fab, params)
            debugFabView = fab
            debugFabParams = params
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add debug fab", e)
        }
    }

    private fun removeDebugFab() {
        debugFabView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        debugFabView = null
        debugFabParams = null
    }

    private fun showDebugSheet() {
        if (debugSheetRoot != null) {
            refreshDebugSheet()
            return
        }
        if (!isDebuggable()) return
        val height = (screenHeight() * 0.65f).toInt().coerceAtLeast(dpInt(320))
        val params = WindowManager.LayoutParams(
            screenWidth(),
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Focusable (unlike the fab): the Ctrl+F field needs IME input.
            // NOT_TOUCH_MODAL keeps touches outside the sheet working.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 0
        }
        val sheet = DebugInspectorViews.createSheet(
            this,
            onRefresh = { refreshDebugSheet() },
            onClose = { dismissDebugSheet() }
        )
        try {
            windowManager.addView(sheet.root, params)
            debugSheetRoot = sheet.root
            debugSheetParams = params
            debugSheet = sheet
            refreshDebugSheet()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add debug sheet", e)
            debugSheetRoot = null
            debugSheetParams = null
            debugSheet = null
        }
    }

    private fun refreshDebugSheet() {
        debugSheet?.setText(snapshotDebugInfo())
    }

    private fun dismissDebugSheet() {
        debugSheetRoot?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        debugSheetRoot = null
        debugSheetParams = null
        debugSheet = null
    }

    /** Current-window snapshot: window list, recent events, node tree if available. */
    private fun snapshotDebugInfo(): String {
        val out = StringBuilder()
        out.appendLine("=== MangaJisho window inspector (DEBUG) ===")
        out.append(DebugWindowInfo.formatWindows(runCatching { windows }.getOrNull(), packageName))
        val events = synchronized(debugEvents) { debugEvents.toList() }
        out.append(DebugWindowInfo.formatEvents(events))
        val (root, source) = activeRoot()
        if (root == null) {
            out.appendLine("--- active window content ---")
            out.appendLine("(unavailable — foreground app exposed no node tree)")
        } else {
            try {
                out.append(DebugWindowInfo.dumpNode(root, source))
            } finally {
                runCatching { root.recycle() }
            }
        }
        return out.toString()
    }

    private fun isOwnNode(node: android.view.accessibility.AccessibilityNodeInfo): Boolean =
        runCatching { node.packageName }.getOrNull()?.toString() == packageName

    /**
     * Active window's node tree, skipping our own overlay windows (the
     * focusable sheet would otherwise be the "active window" and the
     * inspector would dump itself). Prefers [rootInActiveWindow], falling
     * back to each window's own root (active first) — the service-level root
     * is transiently null on some builds even when window roots work. A null
     * from both means the foreground window genuinely exposes nothing (e.g. a
     * secure/DRM window, or a reader with its "secure screen" option on).
     */
    private fun activeRoot(): Pair<android.view.accessibility.AccessibilityNodeInfo?, String> {
        runCatching { rootInActiveWindow }.getOrNull()?.let {
            if (!isOwnNode(it)) return it to "active-root"
            runCatching { it.recycle() }
        }
        val wins = runCatching { windows }.getOrNull().orEmpty()
            .sortedWith(compareBy({ !it.isActive }, { !it.isFocused }))
        for (w in wins) {
            val r = runCatching { w.root }.getOrNull() ?: continue
            if (isOwnNode(r)) {
                runCatching { r.recycle() }
                continue
            }
            return r to "window-${w.id}"
        }
        return null to ""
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
            handleSideTabTap()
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
        const val KEY_SELECTION_SHOW_CONFIRM = "selection_show_confirm"
        const val KEY_SELECTION_TAP_OUTSIDE_CLOSE = "selection_tap_outside_close"
        const val KEY_DEBUG_INSPECTOR = "debug_window_inspector"
        const val POPUP_STYLE_FLOATING = "floating"
        const val POPUP_STYLE_BOTTOM_SHEET = "bottom_sheet"

        private const val POPUP_BG = "#1E1E1E"
        private const val DEBUG_FAB_DP = 56
        private const val PERMISSION_TIMEOUT_MS = 20_000L
        private const val HIDE_SETTLE_MS = 150L
        private const val SELECTION_DEBOUNCE_MS = 220L
        private const val TAG = "SideTabAccessibilityService"

        var instance: SideTabAccessibilityService? = null
            private set

        /** True for debug builds — gates the Settings → Debug menu. */
        fun isDebuggable(context: android.content.Context): Boolean =
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        fun isEnabled(context: android.content.Context): Boolean {            val expectedComponent = android.content.ComponentName(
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