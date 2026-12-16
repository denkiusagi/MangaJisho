package app.mangajisho.overlay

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
import android.view.Choreographer
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.util.ArrayDeque
import kotlin.math.abs
import app.mangajisho.MangaJishoApp
import app.mangajisho.BuildConfig
import app.mangajisho.anki.AnkiAddResult
import app.mangajisho.anki.AnkiButtonRenderer
import app.mangajisho.anki.AnkiButtonState
import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiDuplicateChecker
import app.mangajisho.anki.ButtonMode
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.AnkiRenderContext
import app.mangajisho.anki.DuplicateCardPageBuilder
import app.mangajisho.anki.ScreenshotUpload
import app.mangajisho.anki.cropToScreenshot
import app.mangajisho.anki.encodeScreenshot
import app.mangajisho.audio.AudioButtonRenderer
import app.mangajisho.audio.AudioDebugPageBuilder
import app.mangajisho.audio.AudioManager
import app.mangajisho.audio.AudioSourceType
import app.mangajisho.capture.CapturePermissionActivity
import app.mangajisho.capture.ScreenCaptureService
import app.mangajisho.dictionary.DictionaryFuriganaDictionary
import app.mangajisho.dictionary.GlossaryHtmlRenderer
import app.mangajisho.dictionary.JapaneseText
import app.mangajisho.dictionary.ResultPageBuilder
import app.mangajisho.ocr.FuriganaCleanup
import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrEngineManager
import app.mangajisho.ocr.OcrLine
import app.mangajisho.ocr.OcrResult
import app.mangajisho.ocr.OcrTimeoutException
import app.mangajisho.ocr.SentenceSplitter
import app.mangajisho.ocr.CameraOcrBridge
import app.mangajisho.MainActivity
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelsMissingException
import app.mangajisho.source.MangaSourceInfo
import app.mangajisho.source.TreeSnapshot
import app.mangajisho.source.foreignRoot
import app.mangajisho.source.foreignRootOrNull
import app.mangajisho.ui.theme.DictionaryPageTheme
import app.mangajisho.ui.theme.popupPalette
import app.mangajisho.ui.theme.resolveDictionaryPageTheme
import de.manhhao.hoshi.LookupResult
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class SideTabAccessibilityService : AccessibilityService() {
    private lateinit var windowManager: WindowManager
    private var sideTabView: SideTabView? = null
    private var sideTabParams: WindowManager.LayoutParams? = null
    private var dragBaseX: Int? = null
    private var dragBaseY: Int? = null
    /**
     * Screen bounds captured at drag start and reused for every move: each
     * [screenWidth]/[screenHeight] read is a binder call to the window server,
     * which a per-move read multiplied by ~60 Hz turned into a steady BT/BI
     * hum on the systrace for the whole drag.
     */
    private var dragScreenW = 0
    private var dragScreenH = 0
    /** True from the first move of a side-tab drag until release. */
    private var sideTabDragging = false
    /** X-in-circle drop target shown while the tab is dragged toward the top. */
    private var removeTargetView: RemoveTargetView? = null
    private var removeTargetParams: WindowManager.LayoutParams? = null
    private var removeTargetShown = false
    /** True while the dragged tab hovers over [removeTargetView]. */
    private var removeTargetHot = false
    private var selectionOverlayView: SelectionOverlayView? = null
    private var selectionOverlayParams: WindowManager.LayoutParams? = null
    /**
     * True while a selection session is active but its overlay is detached
     * (hidden via the side-tab eye toggle so the user can adjust the screen
     * underneath). The view reference is kept so it can be re-attached.
     */
    private var selectionOverlayHidden = false
    /**
     * True when the side tab was disabled but is shown temporarily so the
     * selection overlay has its eye (hide/re-show) toggle. Cleared and the tab
     * removed again when the overlay session ends.
     */
    private var sideTabTemporarilyEnabled = false
    /**
     * In-app (Compose) selection session: the app hosts the picker in its own
     * window (the Anki screenshot flows), so the service cannot draw or detach
     * it. Non-null while that picker is up — the service keeps the side tab
     * visible as the hide/re-show (eye) toggle and routes its taps back to this
     * callback so the app can detach/reattach its overlay. Mutually exclusive
     * with [selectionOverlayView] (the service-hosted picker).
     */
    private var externalSelectionToggle: ((Boolean) -> Unit)? = null
    /** Full teardown for the in-app session, used when the tab is disabled mid-session. */
    private var externalSelectionCancel: (() -> Unit)? = null
    /** Whether the in-app picker is attached (crossed eye) or detached (open eye). */
    private var externalSelectionVisible = false
    /**
     * In-flight source prompt (popup add flow): the focusable EditText overlay
     * plus the coroutine continuation resolved when the user confirms/cancels.
     */
    private var sourcePromptView: SourcePromptView? = null
    private var sourcePromptParams: WindowManager.LayoutParams? = null
    private var sourcePromptContinuation: CancellableContinuation<String?>? = null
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
    /** Floating resize drag bases (width/height). */
    private var popupDragBaseWidth: Int? = null
    private var popupDragBaseHeight: Int? = null
    /** Raw bottom-sheet height while dragging the grabber (for the close decision). */
    private var popupDragSheetHeight = 0
    /** Vertical drag velocity (px/s) while dragging the grabber. */
    private var popupDragVelocity = 0f
    private var popupLastDragY = 0f
    private var popupLastDragTime = 0L
    /** Screen size cached per popup open — avoids a metrics binder call per touch move. */
    private var screenWidthCache = 0
    private var screenHeightCache = 0
    /** Latest layout pending for the coalesced (frame-throttled) window relayout. */
    private var pendingPopupParams: WindowManager.LayoutParams? = null
    private var pendingPopupView: View? = null
    private var relayoutPosted = false
    /** True while the popup WebView is hidden (only the OCR field shows). */
    private var popupCollapsed = false
    /** The user's expanded popup size, restored when expanding/collapsing. */
    private var popupExpandedWidth = 0
    private var popupExpandedHeight = 0
    /**
     * True while the inline OCR editor is open. The soft keyboard covers the
     * bottom of the screen and an accessibility overlay window is not moved by
     * it, so the popup is raised to sit above the keyboard (see
     * [updatePopupImeLift]).
     */
    private var popupEditing = false
    /** The popup's y before it was raised for the keyboard; restored on edit end. */
    private var popupEditBaseY: Int? = null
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
    @Volatile
    private var popupAnkiStates: Map<Int, List<AnkiButtonState>> = emptyMap()
    private var popupAnkiJob: Job? = null
    private var popupAnkiGen = 0

    /** Per-entry audio playback states for the shown popup page. */
    @Volatile
    private var popupAudioStates: Map<Int, AudioButtonRenderer.AudioPlayState> =
        emptyMap()

    private var sideTabVisibleBeforeCapture = false
    private var pendingRect: Rect? = null
    /**
     * In-flight overlay OCR request. A new request cancels this job (and bumps
     * [ocrLookupGeneration]) so the latest selection always wins; stale jobs
     * must not clear the new request's [pendingRect] or touch its overlays.
     */
    private var ocrLookupJob: Job? = null
    private var ocrLookupGeneration = 0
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
     *
     * Written from `Dispatchers.Default` flow collectors while the main thread
     * reads them (Anki handlers, dismiss, add), so the identity guards that
     * ignore stale refreshes need the writes to be visible there — these are
     * `@Volatile`'s only job: fields here are single-write, many-read.
     */
    @Volatile
    private var popupResults: List<LookupResult> = emptyList()
    @Volatile
    private var popupQuery: String = ""

    /**
     * The passage behind the popup in both forms. Null when the OCR run produced
     * no readings (detection off, no line geometry, or no furigana), which is also
     * exactly when the kana toggle must stay hidden.
     */
    private var popupFurigana: FuriganaSentence? = null

    /** Bare main text of [popupFurigana]; what [popupQuery] indexes into. */
    private var popupPlainSentence: String = ""

    /**
     * Sentence ranges of [popupPlainSentence] (see [SentenceSplitter]) — the
     * popup's read unit. A multi-sentence balloon shows one sentence at a time
     * in the OCR field, and both the dictionary lookup and the Anki
     * `{sentence}` field are scoped to the sentence containing the anchor.
     * Empty when the passage never got sentence state (plain text hosts).
     */
    private var popupSentences: List<IntRange> = emptyList()

    /** Sentence of [popupSentences] currently displayed / anchored. */
    private var popupSentenceIndex = 0

    /**
     * Characters the user chopped off the displayed sentence's start
     * ([popupTrimLead]) and end ([popupTrimTrail]) with the popup's trim
     * slider, in the current sentence's own coordinates. Both reset to 0 on
     * every passage/sentence change, so they always describe the sentence
     * [popupSentenceIndex] shows; the lookup and the Anki `{sentence}` data
     * are scoped to the kept window.
     */
    private var popupTrimLead = 0
    private var popupTrimTrail = 0

    /**
     * The full OCR'd block (balloon) the current lookup came from, for the
     * Anki `{ocr-text}` marker — the whole unit, of which `{sentence}` is one
     * sentence. Empty when there is no block structure.
     */
    @Volatile
    private var popupBlockText: String = ""

    /**
     * The same span as [popupQuery] but with the readings attached, for the
     * Anki `{sentenceWithFurigana}` field. Empty when there is no furigana data.
     */
    @Volatile
    private var popupSentenceFurigana: String = ""

    /**
     * Manga/chapter read out of the foreground app for the current popup, so an
     * Anki add from this popup carries the series and chapter the word came
     * from. Null when detection is off, or the app in front is not one an
     * integration can read.
     */
    private var popupSource: MangaSourceInfo? = null

    /** Source preview card, opened by long-pressing the side tab. */
    private var sourceInfoView: SourceInfoView? = null
    private var sourceInfoParams: WindowManager.LayoutParams? = null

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
        if (event == null) return
        // The soft keyboard appearing/disappearing is a window change: keep the
        // popup above it while its inline editor is open.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            updatePopupImeLift()
        }
        // Source detection: remember which activity is in front so a detector
        // can recognise a reader by its activity class. No tree is touched
        // here, so this stays free — it just records what the event already
        // carries. `typeWindowStateChanged` is declared in the service config.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            app.sourceManager.onWindowStateChanged(event.packageName?.toString(), event.className?.toString())
        }
        // Debug-only event log for the window inspector. Production path is
        // untouched: with the inspector off this stays an empty stub.
        if (!isDebugInspectorOn()) return
        synchronized(debugEvents) {
            debugEvents.addLast(DebugWindowInfo.summarize(event))
            while (debugEvents.size > 10) debugEvents.removeFirst()
        }
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // A rotation changes the screen bounds, but the tab window keeps its
        // absolute x/y — re-park it on the nearer edge for the new orientation
        // so it does not end up stranded mid-screen.
        val view = sideTabView ?: return
        val params = sideTabParams ?: return
        val prefs = prefs()
        val tabHeight = sideTabHeightPx(prefs)
        // The handle decides its resting width (pill vs eye square), not the shape.
        val tabWidth = view.restingWidth()
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()
        val onRightEdge = prefs.getBoolean(KEY_SIDE_TAB_EDGE, true)
        val yFraction = prefs.getFloat(KEY_SIDE_TAB_Y, 0.5f)
        params.width = tabWidth
        params.height = tabHeight
        params.x = edgeX(onRightEdge, screenWidth, tabWidth)
        params.y = ((screenHeight - tabHeight) * yFraction).toInt()
            .coerceIn(0, (screenHeight - tabHeight).coerceAtLeast(0))
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
        repositionPopupOnRotation()
    }

    /**
     * Re-pins the dictionary popup after a rotation. Its window keeps absolute
     * x/y and the stored expanded size, which describe the *previous*
     * orientation — a floating window can end up off-screen or oversized, and
     * a bottom sheet is always full-width pinned to the bottom.
     */
    private fun repositionPopupOnRotation() {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        refreshScreenSizeCache()
        val screenW = screenWidthCache
        val screenH = screenHeightCache
        if (popupStyle() == POPUP_STYLE_BOTTOM_SHEET) {
            params.width = screenW
            popupExpandedWidth = screenW
            if (!popupCollapsed) {
                popupExpandedHeight = popupExpandedHeight.coerceAtMost((screenH * SHEET_MAX_FRAC).toInt())
                params.height = popupExpandedHeight
                params.y = (screenH - params.height).coerceAtLeast(0)
            } else {
                params.y = params.y.coerceIn(0, (screenH - params.height).coerceAtLeast(0))
            }
        } else {
            if (!popupCollapsed) {
                popupExpandedWidth = popupExpandedWidth.coerceIn(
                    dpInt(FLOAT_MIN_WIDTH_DP), screenW
                )
                popupExpandedHeight = popupExpandedHeight.coerceIn(
                    dpInt(FLOAT_MIN_HEIGHT_DP), (screenH * FLOAT_MAX_FRAC).toInt()
                )
                params.width = popupExpandedWidth
                params.height = popupExpandedHeight
            }
            params.x = params.x.coerceIn(0, (screenW - params.width).coerceAtLeast(0))
            params.y = params.y.coerceIn(0, (screenH - params.height).coerceAtLeast(0))
        }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        removeSideTab()
        finishSourcePrompt(null)
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissSourceInfo()
        dismissToast()
        removeDebugFab()
        dismissDebugSheet()
        ocrScope.cancel()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeSideTab()
        finishSourcePrompt(null)
        dismissSelectionOverlay()
        dismissDictionaryPopup()
        dismissSourceInfo()
        dismissToast()
        removeDebugFab()
        dismissDebugSheet()
        ocrScope.cancel()
        instance = null
        super.onDestroy()
    }

    /**
     * Temporary show/hide used when re-creating the tab (size / position
     * changes). Does not persist and does not touch any selection session.
     */
    fun setSideTabVisible(visible: Boolean) {
        if (visible) showSideTab() else removeSideTab()
    }

    /**
     * User-facing enable/disable (Settings switch, Quick Settings tile, and the
     * drag-to-remove target): persists the preference, then applies it. Turning
     * it off also closes any selection session — otherwise a session hidden via
     * the eye toggle would be left with no way to be restored or dismissed.
     */
    fun setSideTabEnabled(enabled: Boolean) {
        prefs().edit()
            .putBoolean(KEY_SIDE_TAB, enabled)
            .apply()
        if (enabled) showSideTab() else disableSideTab()
    }

    /** Applies visibility, updates the persisted flag, and cleans up sessions. */
    private fun disableSideTab() {
        // The tab is going away: never restore it after a capture.
        sideTabVisibleBeforeCapture = false
        sideTabTemporarilyEnabled = false
        removeSideTab()
        // A selection session (visible OR detached via the eye toggle) is now
        // unreachable, so close it — this is what the "disabling the tab while
        // the overlay is hidden closes the overlay" rule means for both the OCR
        // and the Anki screenshot flows.
        if (pendingAnkiScreenshot != null) {
            // Cancels the in-flight add and dismisses the selection overlay.
            cancelPopupScreenshotFlow()
        } else if (externalSelectionToggle != null) {
            // In-app picker: ask the app to tear its flow down (the tab that
            // owned the session is gone, so the picker would be stranded).
            val cancel = externalSelectionCancel
            externalSelectionToggle = null
            externalSelectionCancel = null
            externalSelectionVisible = false
            cancel?.invoke()
        } else {
            dismissSelectionOverlay()
        }
    }

    fun showSelectionOverlay(
        onConfirm: (Rect) -> Unit = ::runOcrLookup,
        onCancel: (() -> Unit)? = null,
        /** Draw the full-screen capture button (Anki card screenshot flow). */
        showFullScreenshotButton: Boolean = false,
        /** Full-screen capture requested instead of a region. */
        onFullScreenshot: (() -> Unit)? = null
    ) {
        if (selectionOverlayView != null) return

        // The side tab is this session's hide/re-show toggle. If the user has
        // it disabled, show it temporarily (removed again when the overlay
        // closes) so the overlay can never be stranded.
        ensureSideTabForOverlay()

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
        view.showFullScreenshotButton = showFullScreenshotButton
        view.onFullScreenshot = onFullScreenshot
        // Double-tap does what the full-screen button does for this session:
        // the Anki flow's handler when one was given, the Camera OCR handoff
        // otherwise. Only wired when the preference is on — its absence is
        // also what keeps the view's tap-outside close immediate instead of
        // double-tap-aware.
        if (prefs().getBoolean(KEY_SELECTION_DOUBLE_TAP_FULL, true)) {
            view.onDoubleTap = onFullScreenshot ?: ::runFullScreenshotToCameraOcr
        }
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
            applySideTabMode(SideTabView.Mode.EYE_OFF)
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    /** Side-tab tap: hide/re-show toggle during a selection session. */
    private fun handleSideTabTap() {
        val external = externalSelectionToggle
        if (external != null) {
            // In-app picker: flip the state, mirror it on the glyph, then let
            // the app detach/reattach its Compose overlay.
            externalSelectionVisible = !externalSelectionVisible
            applySideTabMode(
                if (externalSelectionVisible) SideTabView.Mode.EYE_OFF
                else SideTabView.Mode.EYE
            )
            external(externalSelectionVisible)
            return
        }
        if (selectionOverlayView != null || selectionOverlayHidden) {
            toggleSelectionOverlay()
        } else {
            // The full-screen button (and the double-tap) hand the frame to
            // the Camera OCR view instead of cropping a region.
            showSelectionOverlay(
                showFullScreenshotButton = true,
                onFullScreenshot = { runFullScreenshotToCameraOcr() }
            )
        }
    }

    /**
     * Starts an in-app selection session: the app draws and captures the picker
     * (Compose + PixelCopy), so the service only makes the side tab the
     * hide/re-show toggle — visible for the session, grown to the square eye
     * glyph even in slim shape, and layering above the app window. [onToggle]
     * is invoked with `true` to show the picker and `false` to hide it;
     * [onCancel] tears the whole flow down (used when the tab is disabled while
     * the session is live, which would otherwise strand the picker).
     *
     * A no-op while the service-hosted picker owns the session.
     */
    fun startInAppSelectionSession(onToggle: (Boolean) -> Unit, onCancel: () -> Unit) {
        if (externalSelectionToggle != null || selectionOverlayView != null) return
        externalSelectionToggle = onToggle
        externalSelectionCancel = onCancel
        externalSelectionVisible = true
        ensureSideTabForOverlay()
        if (sideTabView != null) {
            // Same layering rule as the service-hosted picker: the tab must sit
            // above the app's own overlay window.
            bringSideTabToFront()
            applySideTabMode(SideTabView.Mode.EYE_OFF)
        }
    }

    /** Ends an in-app selection session and restores the side tab. */
    fun endInAppSelectionSession() {
        if (externalSelectionToggle == null) return
        externalSelectionToggle = null
        externalSelectionCancel = null
        externalSelectionVisible = false
        applySideTabMode(SideTabView.Mode.OCR)
        restoreSideTabAfterOverlay()
    }

    /**
     * Hides the side tab for an in-app capture (PixelCopy of the app window) so
     * it never appears in the shot; [restoreSideTabAfterInAppCapture] puts it
     * back in the mode the live session expects.
     */
    fun hideSideTabForInAppCapture() {
        sideTabVisibleBeforeCapture = sideTabVisibleBeforeCapture || sideTabView != null
        removeSideTab()
    }

    /** Restores the side tab after [hideSideTabForInAppCapture]. */
    fun restoreSideTabAfterInAppCapture() {
        if (externalSelectionToggle != null) {
            if (sideTabView == null) showSideTab()
            if (sideTabView != null) {
                bringSideTabToFront()
                applySideTabMode(
                    if (externalSelectionVisible) SideTabView.Mode.EYE_OFF
                    else SideTabView.Mode.EYE
                )
            }
        } else if (sideTabVisibleBeforeCapture) {
            showSideTab()
        }
        sideTabVisibleBeforeCapture = false
    }

    /**
     * Side-tab long press: run a source detection and show what it found.
     *
     * Kept off the ordinary tap so the OCR flow is untouched — this is the
     * feedback/test surface for [app.mangajisho.source.SourceManager],
     * and it is the only way to see a detection without doing an OCR lookup
     * first.
     */
    private fun showSourcePreview() {
        ocrScope.launch {
            val info = detectSource()
            showSourceInfo(info)
        }
    }

    /**
     * Reads the foreground app's manga/chapter. Null when no enabled
     * integration recognises it, or when it recognises it but nothing is
     * readable even after a reveal.
     */
    suspend fun detectSource(): MangaSourceInfo? =
        runCatching { app.sourceManager.detect(this) }
            .onFailure { Log.w(TAG, "Source detection failed", it) }
            .getOrNull()

    /**
     * Entry point for Android's text-selection toolbar (`ACTION_PROCESS_TEXT`),
     * fired by [ProcessTextActivity] when the user selects text in any app and
     * picks MangaJisho. The string is already in hand, so this skips capture and
     * OCR entirely and goes straight to lookup + popup, anchored near the node
     * the text came from when the tree behind us exposes it.
     *
     * Must run on the main thread (it touches [WindowManager]); [ProcessTextActivity]
     * always calls it from the UI thread.
     */
    fun processSelectedText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        ocrScope.launch {
            try {
                val sentence = FuriganaSentence.plain(trimmed)
                // hoshidicts only matches prefixes, so leading punctuation/quotes
                // would block every match — start at the first word character.
                val lookupStart = JapaneseText.firstJapaneseIndex(sentence.plain)
                // No capture here, so no source detection: the reader is not
                // necessarily in front, and a reveal would inject stray taps.
                popupSource = null
                val anchor = nodeBoundsForText(trimmed)
                val page = buildResultsHtml(sentence.plain.substring(lookupStart))
                showDictionaryPopup(sentence, page, lookupStart, anchor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Process-text lookup failed", e)
                toast("Lookup failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /**
     * Screen bounds of the smallest visible node in the app behind us whose text
     * contains [needle], for anchoring the popup near the selection. Null when
     * the tree is unavailable or nothing matches — an image-only page has no
     * text node, and the popup then just centres.
     */
    private fun nodeBoundsForText(needle: String): Rect? {
        val root = foreignRootOrNull() ?: return null
        try {
            val bounds = Rect()
            var best: Rect? = null
            var bestArea = Long.MAX_VALUE
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.addLast(root)
            var visited = 0
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                try {
                    if (visited++ >= TreeSnapshot.MAX_NODES) continue
                    val nodeText = runCatching { node.text }.getOrNull()?.toString()
                    if (!nodeText.isNullOrEmpty() && nodeText.contains(needle) &&
                        runCatching { node.isVisibleToUser }.getOrDefault(false) &&
                        runCatching { node.getBoundsInScreen(bounds) }.isSuccess
                    ) {
                        val area = bounds.width().toLong() * bounds.height().toLong()
                        if (area in 1 until bestArea) {
                            bestArea = area
                            best = Rect(bounds)
                        }
                    }
                    val children = runCatching { node.childCount }.getOrDefault(0)
                    for (i in 0 until children) {
                        runCatching { node.getChild(i) }.getOrNull()?.let { stack.addLast(it) }
                    }
                } finally {
                    if (node !== root) runCatching { node.recycle() }
                }
            }
            return best
        } catch (e: Exception) {
            Log.w(TAG, "Selection anchor lookup failed", e)
            return null
        } finally {
            runCatching { root.recycle() }
        }
    }

    /** Detects and shows the result card. Never throws into the overlay. */
    private fun showSourceInfo(info: MangaSourceInfo?) {
        dismissSourceInfo()
        val view = SourceInfoView(this, popupPalette(popupPageTheme().scheme))
        view.bind(
            info,
            status = when {
                info != null && !info.isEmpty -> ""
                else -> "No manga reader detected"
            }
        )
        view.onClose = { dismissSourceInfo() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Not focusable: the card has no text input, and a focusable
            // full-screen overlay would pull up the IME over the reader it is
            // describing. Outside taps still land, which is what dismisses it.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }

        try {
            windowManager.addView(view, params)
            sourceInfoView = view
            sourceInfoParams = params
            if (sideTabView != null) bringSideTabToFront()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add source info overlay", e)
        }
    }

    private fun dismissSourceInfo() {
        val view = sourceInfoView ?: return
        sourceInfoView = null
        sourceInfoParams = null
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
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
            applySideTabMode(SideTabView.Mode.EYE)
        } else if (view != null && params != null && selectionOverlayHidden) {
            try {
                windowManager.addView(view, params)
                selectionOverlayHidden = false
                bringSideTabToFront()
                applySideTabMode(SideTabView.Mode.EYE_OFF)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Ensures the side tab exists for a selection session. A tab the user has
     * disabled is shown temporarily (and removed again by
     * [restoreSideTabAfterOverlay]); this guarantees the eye toggle is always
     * reachable while the overlay is open.
     */
    private fun ensureSideTabForOverlay() {
        if (sideTabView != null) return
        if (!prefs().getBoolean(KEY_SIDE_TAB, false)) {
            sideTabTemporarilyEnabled = true
            showSideTab()
        }
    }

    /** Removes a temporarily-shown side tab once the overlay session ends. */
    private fun restoreSideTabAfterOverlay() {
        if (!sideTabTemporarilyEnabled) return
        sideTabTemporarilyEnabled = false
        // Only remove it if the user did not enable the tab for real meanwhile.
        if (!prefs().getBoolean(KEY_SIDE_TAB, false)) {
            removeSideTab()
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
        if (pendingAnkiScreenshot != null) return
        // A newer request supersedes the previous one. Cancelling it (instead
        // of ignoring the new request while pendingRect is set) is what keeps
        // the confirm button working after a slow or hung lookup.
        ocrLookupJob?.cancel()
        val token = ++ocrLookupGeneration
        val anchor = Rect(rect)
        pendingRect = anchor
        dismissSelectionOverlay()
        hideForCapture()

        lateinit var job: Job
        job = ocrScope.launch(start = CoroutineStart.LAZY) {
            var source: Deferred<*>? = null
            var frame: Bitmap? = null
            var crop: Bitmap? = null
            try {
                // Hard deadline for the whole OCR request. The engine manager
                // also times the recognition call itself (for camera OCR and
                // for engines that block off this dispatcher); this covers
                // capture and source detection too.
                val completion = withTimeoutOrNull(OcrEngineManager.OCR_REQUEST_TIMEOUT_MS) {
                    frame = captureScreenFrame()
                    if (!isActiveOcrRequest(token)) return@withTimeoutOrNull
                    restoreSideTab()
                    val capturedFrame = frame
                    if (capturedFrame == null) {
                        toast("Could not capture the screen")
                        return@withTimeoutOrNull
                    }

                    val region = cropToRect(capturedFrame, selectionToFrameRect(anchor))
                    crop = region

                    // Source detection runs alongside OCR rather than before it:
                    // the frame is already captured, so the click an integration
                    // may make to reveal its chrome cannot affect the crop, and
                    // the two costs overlap instead of adding up.
                    source = async { detectSource() }

                    // `runCatching` cannot express "this cancellation is not an
                    // OCR failure": it reported a user leaving the screen as a
                    // toast. Re-throw it; real failures keep the same handling.
                    val rawResult = try {
                        app.ocrEngineManager.recognizeText(region)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "OCR failed", e)
                        if (isActiveOcrRequest(token)) {
                            // A missing model is a setup step, not a crash: point
                            // the user at the download screen instead of a stack
                            // trace.
                            val missing = e as? ModelsMissingException
                            toast(
                                when {
                                    e is OcrTimeoutException -> "OCR timed out"
                                    missing != null ->
                                        "Download the ${missing.packTitle} model " +
                                            "(${ModelRepository.formatBytes(missing.sizeBytes)}) " +
                                            "in Settings → OCR"
                                    else -> "OCR failed: ${e.message ?: "unknown error"}"
                                }
                            )
                        }
                        return@withTimeoutOrNull
                    }
                    if (!isActiveOcrRequest(token)) return@withTimeoutOrNull

                    val result = when (rawResult) {
                        is OcrResult.DetectionEmpty -> {
                            toast("No text detected in the selection")
                            return@withTimeoutOrNull
                        }
                        is OcrResult.EngineEmpty -> {
                            toast("${rawResult.engineName} found no text")
                            return@withTimeoutOrNull
                        }
                        is OcrResult.Success -> rawResult
                    }
                    // The recognized text is the user's content: keep it out of
                    // logcat outside debug builds, where other processes can read it.
                    if (BuildConfig.DEBUG) Log.i(TAG, "OCR result: ${result.text}")

                    // The read unit is one block (balloon): a selection spanning
                    // several opens on the first in reading order, the others are
                    // reachable through the image stage (camera flow). Without
                    // block geometry (detection off, whole-image engine) the whole
                    // passage stays the one unit, as before.
                    val block = result.blocks.firstOrNull()
                    val sentence = block?.let { it.furigana ?: FuriganaSentence.plain(it.text) }
                        ?: (result.furigana ?: FuriganaSentence.plain(result.text))
                    popupBlockText = block?.plainText ?: result.text

                    // Start the lookup at the first character that can begin a word:
                    // hoshidicts only matches prefixes of the string it is given, so
                    // leading punctuation/quotes would otherwise block every match.
                    // The dictionary always sees the bare main text (the readings are
                    // annotation for the eye, never part of a query); the highlight
                    // lives in plain-text coordinates and the popup maps it onto
                    // whichever form is displayed. Both the lookup and the Anki
                    // `{sentence}` data are scoped to the sentence containing the
                    // anchor — the popup reads one sentence at a time.
                    val lookupStart = JapaneseText.firstJapaneseIndex(sentence.plain)
                    val sentences = SentenceSplitter.split(sentence.plain)
                    val sentenceIndex = SentenceSplitter.sentenceIndexAt(sentences, lookupStart)
                    val range = sentences.getOrNull(sentenceIndex)
                    val lookupEnd =
                        ((range?.last ?: sentence.plain.length - 1) + 1)
                            .coerceAtMost(sentence.plain.length)
                    val ankiSentence = range?.let { sentence.plain.substring(it) } ?: sentence.plain
                    val ankiSentenceFurigana = if (sentence.hasFurigana && range != null) {
                        FuriganaSentence.slice(sentence, range.first, range.last + 1).annotated
                    } else {
                        ""
                    }
                    // Build the dictionary page while source detection is still
                    // running. The lookup + rendering run on Dispatchers.Default,
                    // the reveal/read choreography polls on the main thread, so the
                    // popup appears when the slower of the two finishes instead of
                    // paying source detection's whole cost on top of the lookup.
                    val page = async {
                        buildResultsHtml(
                            sentence.plain.substring(lookupStart, lookupEnd),
                            ankiSentence,
                            ankiSentenceFurigana
                        )
                    }
                    popupSource = source.await()
                    val built = page.await()
                    if (!isActiveOcrRequest(token)) return@withTimeoutOrNull
                    showDictionaryPopup(sentence, built, lookupStart, anchor)
                }
                if (completion == null && isActiveOcrRequest(token)) {
                    toast("OCR timed out")
                }
            } catch (e: CancellationException) {
                if (isActiveOcrRequest(token)) restoreSideTab()
                throw e
            } catch (e: Throwable) {
                if (isActiveOcrRequest(token)) {
                    Log.e(TAG, "OCR lookup failed", e)
                    toast("OCR lookup failed: ${e.message ?: "unknown error"}")
                    restoreSideTab()
                }
            } finally {
                // Cancel (not just forget) detection on every exit: even the
                // success path's `await()` leaves nothing pending, and failure
                // paths above must stop the choreography's taps mid-flight.
                source?.cancel()
                val capturedFrame = frame
                if (capturedFrame != null && capturedFrame !== crop) {
                    runCatching { capturedFrame.recycle() }
                }
                runCatching { crop?.recycle() }
                if (isActiveOcrRequest(token)) {
                    pendingRect = null
                    if (ocrLookupJob === job) ocrLookupJob = null
                }
            }
        }
        ocrLookupJob = job
        job.start()
    }

    private fun isActiveOcrRequest(token: Int): Boolean = token == ocrLookupGeneration

    /**
     * Full-screen capture requested from the plain OCR session's selection
     * overlay (the full-screen button or a double-tap): the whole frame goes
     * to the Camera OCR view (the OCR tab's photo flow), which runs the usual
     * detection/OCR pipeline and shows the blocks — no crop, no popup. The
     * app is foregrounded on the OCR tab via [CameraOcrBridge].
     *
     * No-op while another capture/Anki flow owns the session.
     */
    private fun runFullScreenshotToCameraOcr() {
        if (pendingAnkiScreenshot != null) return
        // A new OCR request (even the camera handoff) supersedes an in-flight
        // region lookup, so the button responds even after a slow lookup.
        ocrLookupJob?.cancel()
        val token = ++ocrLookupGeneration
        pendingRect = null
        dismissSelectionOverlay()
        lateinit var job: Job
        job = ocrScope.launch(start = CoroutineStart.LAZY) {
            try {
                hideForCapture()
                val frame = captureScreenFrame()
                if (!isActiveOcrRequest(token)) {
                    frame?.recycle()
                    return@launch
                }
                restoreSideTab()
                if (frame == null) {
                    toast("Could not capture the screen")
                    return@launch
                }
                CameraOcrBridge.postFullScreenshot(frame)
                startActivity(
                    Intent(this@SideTabAccessibilityService, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                        .putExtra(MainActivity.EXTRA_OPEN_CAMERA_OCR, true)
                )
            } catch (e: CancellationException) {
                if (isActiveOcrRequest(token)) restoreSideTab()
                throw e
            } catch (e: Throwable) {
                if (isActiveOcrRequest(token)) {
                    Log.e(TAG, "Full-screen capture failed", e)
                    toast("Could not capture the screen")
                    restoreSideTab()
                }
            } finally {
                if (isActiveOcrRequest(token) && ocrLookupJob === job) {
                    ocrLookupJob = null
                }
            }
        }
        ocrLookupJob = job
        job.start()
    }

    /**
     * Popup lookup launched from the app itself — the camera OCR tab's
     * "popup dictionary" destination. The passage is already known (a tapped
     * block's text, with its readings when the run found any), so there is no
     * capture and no source detection: the same popup the screen-OCR flow
     * uses appears over the app, with the sentence units, Anki and audio
     * buttons fully wired.
     *
     * [anchor] is a **screen**-coordinate rect to place the popup near (the
     * tapped block's on-screen box), or null to center it.
     *
     * No-op when the service is mid-OCR or an Anki screenshot flow — those
     * own the popup.
     */
    fun showPopupLookupFromApp(sentence: FuriganaSentence, anchor: Rect?) {
        if (pendingAnkiScreenshot != null) return
        if (ocrLookupJob != null || pendingRect != null) {
            ocrLookupJob?.cancel()
            ++ocrLookupGeneration
            pendingRect = null
            restoreSideTab()
        }
        ocrScope.launch {
            try {
                val lookupStart = JapaneseText.firstJapaneseIndex(sentence.plain)
                val sentences = SentenceSplitter.split(sentence.plain)
                val sentenceIndex = SentenceSplitter.sentenceIndexAt(sentences, lookupStart)
                val range = sentences.getOrNull(sentenceIndex)
                val lookupEnd =
                    ((range?.last ?: sentence.plain.length - 1) + 1)
                        .coerceAtMost(sentence.plain.length)
                val ankiSentence = range?.let { sentence.plain.substring(it) } ?: sentence.plain
                val ankiSentenceFurigana = if (sentence.hasFurigana && range != null) {
                    FuriganaSentence.slice(sentence, range.first, range.last + 1).annotated
                } else {
                    ""
                }
                val page = buildResultsHtml(
                    sentence.plain.substring(lookupStart, lookupEnd),
                    ankiSentence,
                    ankiSentenceFurigana
                )
                // In-app lookups have no reader in the foreground to read a
                // source from; a stale one must not stamp this card.
                popupSource = null
                popupBlockText = sentence.plain
                showDictionaryPopup(sentence, page, lookupStart, anchor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Popup lookup failed", e)
                toast("Lookup failed: ${e.message ?: "unknown error"}")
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
        // result is usable by software-only rendering (Canvas/OCR). The wrapped
        // bitmap itself owns no pixels, but not releasing it keeps a native
        // wrapper alive until finalization, so recycle the copy's source at once.
        val copy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
        runCatching { wrapped.recycle() }
        return copy
    }

    /** Hides the side tab + popup so they never appear in the captured frame. */
    private fun hideForCapture() {
        // Preserve a pending restore from a superseded capture: the old job may
        // have already hidden the tab, and this request must still put it back.
        sideTabVisibleBeforeCapture = sideTabVisibleBeforeCapture || sideTabView != null
        removeSideTab()
        dismissDictionaryPopup()
        // Debug-only: keep the inspector out of captures too (null-safe no-op
        // when the inspector is off, so production behavior is unchanged).
        debugVisibleBeforeCapture =
            debugVisibleBeforeCapture || debugFabView != null || debugSheetRoot != null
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
        sideTabVisibleBeforeCapture = false
        debugVisibleBeforeCapture = false
    }

    /**
     * Hides the side tab + popup for a screenshot capture WITHOUT destroying
     * the popup (unlike [hideForCapture], which dismisses it): the popup page
     * behind the in-flight Anki add must survive the capture.
     */
    private fun hideOverlaysForScreenshotCapture() {
        sideTabVisibleBeforeCapture = sideTabVisibleBeforeCapture || sideTabView != null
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
        debugVisibleBeforeCapture =
            debugVisibleBeforeCapture || debugFabView != null || debugSheetRoot != null
        removeDebugFab()
        dismissDebugSheet()
    }

    /**
     * Hides only the dictionary popup for a selection session (the side tab
     * stays visible so it can act as the eye toggle), without destroying it.
     */
    private fun hidePopupForSelectionOverlay() {
        val popup = dictionaryPopupView
        val params = dictionaryPopupParams
        if (popup != null && params != null && !popupHiddenForScreenshot) {
            try {
                windowManager.removeView(popup)
            } catch (_: Exception) {
            }
            popupHiddenForScreenshot = true
        }
    }

    /** Re-attaches a popup hidden by [hidePopupForSelectionOverlay]. */
    private fun restorePopupAfterSelectionOverlay() {
        if (!popupHiddenForScreenshot) return
        popupHiddenForScreenshot = false
        val popup = dictionaryPopupView
        val params = dictionaryPopupParams
        if (popup != null && params != null) {
            try {
                windowManager.addView(popup, params)
            } catch (_: Exception) {
                dictionaryPopupView = null
                dictionaryPopupParams = null
            }
        }
    }

    /** Re-attaches the side tab + debug fab detached for a capture (no popup). */
    private fun restoreSideTabAndDebugAfterCapture() {
        if (sideTabVisibleBeforeCapture) {
            showSideTab()
        }
        if (debugVisibleBeforeCapture) {
            showDebugFab()
        }
        sideTabVisibleBeforeCapture = false
        debugVisibleBeforeCapture = false
    }

    /** Re-attaches what [hideOverlaysForScreenshotCapture] detached. */
    private fun restoreOverlaysAfterScreenshotCapture() {
        restoreSideTabAndDebugAfterCapture()
        restorePopupAfterSelectionOverlay()
    }

    /** Whether an Anki screenshot should close the popup instead of hiding it. */
    private fun closePopupForAnkiScreenshot(): Boolean =
        prefs().getBoolean(KEY_POPUP_CLOSE_FOR_ANKI_SCREENSHOT, false)

    /**
     * Shows the source prompt overlay and suspends until the user confirms
     * (returns the text, possibly blank) or cancels (returns null). Pre-filled
     * with the last value when [AnkiSettings.sourceRememberLast] is on.
     */
    private suspend fun awaitSourceInput(): String? =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { mainHandler.post { dismissSourcePrompt() } }
            mainHandler.post {
                if (sourcePromptView != null) {
                    cont.resume(null)
                    return@post
                }
                val settings = app.ankiManager.settings.value
                val initial = if (settings.sourceRememberLast) app.ankiManager.lastSource() else ""
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    // Focusable (no FLAG_NOT_FOCUSABLE) so the EditText can take
                    // IME input; NOT_TOUCH_MODAL keeps touches outside the card
                    // working. ADJUST_RESIZE/ALWAYS_VISIBLE pops the keyboard.
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    softInputMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                }
                val view = SourcePromptView(this, popupPalette(popupPageTheme().scheme))
                view.onCancel = { finishSourcePrompt(null) }
                view.onSubmit = { text -> finishSourcePrompt(text) }
                try {
                    windowManager.addView(view, params)
                    sourcePromptView = view
                    sourcePromptParams = params
                    sourcePromptContinuation = cont
                    view.prepare(initial)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add source prompt", e)
                    cont.resume(null)
                }
            }
        }

    /** Resolves a pending source prompt with [value] and tears the window down. */
    private fun finishSourcePrompt(value: String?) {
        val cont = sourcePromptContinuation
        sourcePromptContinuation = null
        dismissSourcePrompt()
        if (cont != null && cont.isActive) cont.resume(value)
    }

    private fun dismissSourcePrompt() {
        sourcePromptView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        sourcePromptView = null
        sourcePromptParams = null
    }

    /**
     * Crops [frame] to [rect] (clamped). May return [frame] itself — see
     * [cropToScreenshot] for why — so callers must be done reading the result
     * before recycling the frame (this flow OCRs first, then recycles).
     */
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
        val audio: Deferred<AudioManager.AnkiAudio?>,
        /**
         * The passage with readings at capture time — kept here because the
         * popup may be closed (and its furigana state cleared) before the card
         * is created when the "close popup when screenshotting" option is on.
         */
        val sentenceWithFurigana: String,
        /**
         * Reader metadata captured at tap time. `dismissDictionaryPopup()`
         * clears the popup's own `popupSource`, so without this snapshot a
         * card added after the "close popup when screenshotting" step renders
         * an empty `{source}`.
         */
        val source: MangaSourceInfo?,
        /** Whole OCR block at tap time, for `{ocr-text}` (also cleared by the close). */
        val blockText: String
    )

    /**
     * Looks [text] up and renders the page. [ankiSentence] is what the Anki
     * `{sentence}` field receives — the **full sentence containing the anchor**
     * when the popup is in sentence units (not the looked-up remainder, which
     * only runs from the anchor); [ankiSentenceFurigana] is the same span with
     * the readings attached, for `{sentenceWithFurigana}`. Neither is sent to
     * the dictionary.
     */
    private suspend fun buildResultsHtml(
        text: String,
        ankiSentence: String = text,
        ankiSentenceFurigana: String = ""
    ): LookupPage =
        withContext(Dispatchers.Default) {
        val app = app
        popupQuery = ankiSentence
        popupSentenceFurigana = ankiSentenceFurigana
        if (app.dictionaryManager.dictionaries.value.isEmpty()) {
            app.dictionaryManager.importFromZipDir(
                File(getExternalFilesDir(null), "dictionaries")
            )
        }
        val results = app.dictionaryManager.lookup(text)
        // A cancelled/superseded lookup must not overwrite the state behind a
        // newer popup that may already be showing.
        currentCoroutineContext().ensureActive()
        popupResults = results
        // Fresh lookup: UNKNOWN buttons first, then the deck probe below
        // re-renders with live states (never blocks first paint).
        popupAnkiStates = emptyMap()
        popupAudioStates = emptyMap()
        val page = renderResultsHtml(results, text)
        schedulePopupAnkiRefresh(results, ankiSentence)
        page
    }

    /**
     * The annotated counterpart of the plain suffix starting at [plainAnchor],
     * i.e. what an Anki `{sentenceWithFurigana}` field should receive for the
     * current lookup. Empty when [sentence] is null or has no readings.
     *
     * Takes the sentence as a parameter rather than reading [popupFurigana]:
     * callers need it *before* [showDictionaryPopup] stores that field, and
     * after that call the field is the authoritative copy.
     *
     * Covers exactly the same characters as `popupPlainSentence.substring(
     * plainAnchor)`, so the two fields can be swapped freely.
     */
    private fun furiganaSuffixAt(sentence: FuriganaSentence?, plainAnchor: Int): String {
        if (sentence == null || !sentence.hasFurigana) return ""
        return sentence.annotated.substring(
            sentence.annotatedIndexOf(plainAnchor.coerceIn(0, sentence.plain.length))
        )
    }

    /**
     * Note context for the current popup lookup.
     *
     * `sentence` is the bare text, always — readings go to the separate
     * `sentenceWithFurigana` variable so the stock `{sentence}` marker stays
     * usable on the stock Yomitan template without the user having to edit it.
     *
     * The reader metadata rides along whether or not this host's card format
     * mentions it: `{source}` builds itself out of [MangaSourceInfo.sourceLabel]
     * on the template side, and the individual parts are there for a format that
     * wants them laid out differently.
     */
    private fun popupNoteContext(
        query: String,
        sentenceWithFurigana: String = popupSentenceFurigana,
        source: MangaSourceInfo? = popupSource,
        blockText: String = popupBlockText
    ) = buildPopupNoteContext(query, sentenceWithFurigana, source, blockText)

    /**
     * Whether this add needs to ask the user for a source.
     *
     * Skipped whenever [popupSource] can answer on its own — the whole point of
     * the detection is that a `{source}` field needs nothing from the user when
     * the reader was already telling us. The manual prompt still appears for
     * everything the detection could not cover: a non-reader app in the
     * foreground, no matching integration, or the reader showing no title.
     */
    private fun shouldPromptSource(
        inApp: Boolean = false,
        detectedSource: String = popupSource?.sourceLabel.orEmpty()
    ): Boolean =
        app.ankiManager.shouldPromptSource(inApp, detectedSource)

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
            // Patch the buttons in place (mjPatchAnki + server-rendered
            // snippets — the exact mechanism a button tap uses) instead of
            // re-rendering and `replaceHtml`-ing the whole page: a full reload
            // blanks the WebView and re-parses the entire page right after the
            // popup's first paint, which read as the popup flashing/drawing
            // twice on every show. Patch parity (patched DOM == rebuilt DOM)
            // is guaranteed by AnkiPhase1Test, so the page ends up identical
            // to what a rebuild would have produced.
            val formats = app.ankiManager.settings.value.cardFormats
            for ((entryIndex, cells) in states) {
                for (state in cells) {
                    val format = formats.getOrNull(state.formatIndex) ?: continue
                    putPopupAnki(
                        entryIndex,
                        AnkiButtonRenderer.Button(
                            state.formatIndex, state, format.name, format.icon,
                            state.addAnyway
                        )
                    )
                }
            }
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
        val theme = popupPageTheme()
        val html = ResultPageBuilder.build(
            results,
            styles,
            app.dictionaryManager::getTag,
            app.dictionaryManager::getDictionaryMeta,
            darkMode = theme.dark,
            backgroundColor = theme.backgroundHex,
            mediaLoader = { dictName, path ->
                app.dictionaryManager.getMediaFile(dictName, path)
            },
            anki = anki,
            audioEnabled = true,
            audioDebug = app.audioManager.debugEnabled.value,
            audioStates = popupAudioStates,
            scriptsAllowed = app.dictionaryManager::isScriptsAllowed
        )
        return LookupPage(html, results.first().matched.length)
    }

    /** Minimal page showing the OCR'd text when no dictionary matches. */
    private fun buildFallbackHtml(text: String): String {
        val theme = popupPageTheme()
        // `text` is untrusted: it is OCR output, the selected string handed in by
        // ProcessTextActivity, or a link query. The popup WebView runs JavaScript
        // and has `mangajisho-anki://` / `mangajisho-audio://` handlers bound, so
        // it must be HTML-escaped rather than interpolated raw.
        val escaped = GlossaryHtmlRenderer.escape(text)
        return """
        <!DOCTYPE html>
        <html>
        <head>
        <meta charset="utf-8"/>
        <style>
        html, body {
            margin: 0; padding: 12px;
            background: ${theme.backgroundHex};
            color: ${theme.textHex};
            font-family: -apple-system, 'Segoe UI', Roboto, 'Noto Sans JP', sans-serif;
            font-size: 14px;
        }
        .mj-ocr {
            font-size: 20px;
            margin-bottom: 12px;
            color: ${theme.mutedHex};
        }
        </style>
        </head>
        <body>
        <div class="mj-ocr">$escaped</div>
        <div>No dictionary results for "$escaped".</div>
        </body>
        </html>
        """.trimIndent()
    }

    /** Resolved popup page theme (dark mode + background) from appearance settings. */
    private fun popupPageTheme(): DictionaryPageTheme {
        val appearance = app.appearanceManager.state.value
        return resolveDictionaryPageTheme(this, appearance, appearance.popupUseAppBackground)
    }

    private fun showDictionaryPopup(
        sentence: FuriganaSentence,
        page: LookupPage,
        plainAnchor: Int,
        anchor: Rect?
    ) {
        // [dismissDictionaryPopup] wipes the per-page state fields, but this
        // page's results/query/source were usually set *before* this call
        // (buildResultsHtml runs while detection still runs, `popupSource` is
        // awaited after). Snapshot and restore them across the teardown so a
        // replaced page keeps what it was built from; the passage fields below
        // are assigned fresh either way.
        val previousResults = popupResults
        val previousQuery = popupQuery
        val previousSource = popupSource
        val previousBlockText = popupBlockText
        dismissDictionaryPopup()
        popupResults = previousResults
        popupQuery = previousQuery
        popupSource = previousSource
        popupBlockText = previousBlockText

        // Store the passage *after* the teardown above: `dismissDictionaryPopup`
        // clears these fields (a popup without a passage owns none), so setting
        // them before this call — as the OCR flow used to — left
        // `popupPlainSentence` empty for the life of the popup, and every
        // `scheduleLookup` guard (`anchor >= popupPlainSentence.length`)
        // rejected the tap. Highlight and tap kept working; no lookup ran.
        popupFurigana = sentence.takeIf { it.hasFurigana }
        popupPlainSentence = sentence.plain
        // Sentence units for the popup's OCR field: the anchored sentence is
        // what shows (and what `{sentence}` receives), chevrons navigate.
        popupSentences = SentenceSplitter.split(sentence.plain)
        popupSentenceIndex = SentenceSplitter.sentenceIndexAt(popupSentences, plainAnchor)
        // A fresh popup starts untrimmed: the slider's window belongs to the
        // sentence it was set on and never outlives it.
        popupTrimLead = 0
        popupTrimTrail = 0
        // Same teardown wiped the Anki `{sentenceWithFurigana}` payload, which
        // `buildResultsHtml` had stored just before this call. Recompute it from
        // the restored passage so the two never disagree — scoped to the
        // anchored sentence, exactly as `scheduleLookup` would write it.
        popupSentenceFurigana = if (popupFurigana?.hasFurigana == true) {
            val range = popupSentences.getOrNull(popupSentenceIndex)
            if (range != null) {
                FuriganaSentence.slice(popupFurigana!!, range.first, range.last + 1).annotated
            } else {
                furiganaSuffixAt(popupFurigana, plainAnchor)
            }
        } else {
            ""
        }

        val style = popupStyle()
        refreshScreenSizeCache()
        val screenW = screenWidthCache
        val screenH = screenHeightCache

        val preferences = prefs()
        val expandedWidth: Int
        val expandedHeight: Int
        val startX: Int
        val startY: Int

        if (style == POPUP_STYLE_BOTTOM_SHEET) {
            expandedWidth = screenW
            val frac = preferences.getFloat(KEY_POPUP_SHEET_HEIGHT, 0.65f)
            expandedHeight = (screenH * frac).toInt()
                .coerceIn(dpInt(SHEET_MIN_DP), (screenH * SHEET_MAX_FRAC).toInt())
            startX = 0
            startY = screenH - expandedHeight
        } else {
            val wFrac = preferences.getFloat(KEY_POPUP_FLOAT_WIDTH, 0.72f)
            val hFrac = preferences.getFloat(KEY_POPUP_FLOAT_HEIGHT, 0.60f)
            expandedWidth = (screenW * wFrac).toInt()
                .coerceIn(dpInt(FLOAT_MIN_WIDTH_DP), screenW)
            expandedHeight = (screenH * hFrac).toInt()
                .coerceIn(dpInt(FLOAT_MIN_HEIGHT_DP), (screenH * FLOAT_MAX_FRAC).toInt())
            startX = ((anchor?.right ?: (screenW - expandedWidth) / 2) + dpInt(8))
                .coerceIn(0, (screenW - expandedWidth).coerceAtLeast(0))
            startY = (anchor?.top ?: (screenH - expandedHeight) / 2)
                .coerceIn(0, (screenH - expandedHeight).coerceAtLeast(0))
        }

        val params = WindowManager.LayoutParams(
            expandedWidth,
            expandedHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        popupCollapsed = false
        popupExpandedWidth = expandedWidth
        popupExpandedHeight = expandedHeight

        val theme = popupPageTheme()
        val view = DictionaryPopupView(
            this,
            popupPalette(theme.scheme),
            theme.scheme,
            roundTopOnly = style == POPUP_STYLE_BOTTOM_SHEET,
            resizable = style != POPUP_STYLE_BOTTOM_SHEET,
            outline = app.appearanceManager.state.value.dictionaryOutline,
            allowExternalResources = { app.dictionaryManager.externalResourcesAllowed.value }
        )
        if (style != POPUP_STYLE_BOTTOM_SHEET) {
            view.setResizeEnabled(!preferences.getBoolean(KEY_POPUP_FLOAT_LOCK, false))
        }
        applyPopupSentenceView(view, popupSentenceIndex, sentence)
        view.setSelectionBarVisible(
            preferences.getBoolean(KEY_POPUP_SHOW_BAR, true)
        )
        view.setTrimFeatureEnabled(
            preferences.getBoolean(KEY_POPUP_SHOW_TRIM, false),
            preferences.getBoolean(KEY_POPUP_TRIM_SHOWN_AT_START, true)
        )
        view.showOcrWord(plainAnchor, page.matchedLength)
        view.onAnchorChanged = { scheduleLookup(currentPopupAnchor()) }
        view.onSentenceStep = { delta -> stepPopupSentence(delta) }
        view.onTrimChanged = { lead, trail -> handlePopupTrim(lead, trail) }
        view.onTextEdited = { newText -> scheduleEditedLookup(newText) }
        view.onEditModeChanged = { editing -> setPopupEditMode(editing) }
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
        view.onAnkiDuplicate = { entry, format ->
            showDuplicateCard(entry, format)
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
        view.onGrabberTap = { togglePopupCollapsed() }
        view.onDragStart = { popupDragVelocity = 0f; popupLastDragTime = 0L }
        view.onDrag = { deltaX, deltaY -> handlePopupDrag(deltaX, deltaY) }
        view.onDragEnd = { handlePopupDragEnd() }
        view.onResize = { deltaX, deltaY -> handleFloatingResize(deltaX, deltaY) }
        view.onResizeEnd = { handleFloatingResizeEnd() }

        // "Hidden at start": open collapsed on the sentence row. Done after the
        // view is built because the hidden height depends on the selection bar
        // being configured already, and the expanded height/position stay in
        // `popupExpandedHeight` so the grabber tap can expand back to them.
        if (preferences.getBoolean(KEY_POPUP_HIDDEN_AT_START, false)) {
            popupCollapsed = true
            view.setCollapsed(true)
            val collapsedH = view.collapsedHeightPx()
            params.height = collapsedH
            params.y = if (style == POPUP_STYLE_BOTTOM_SHEET) {
                screenH - collapsedH
            } else {
                params.y.coerceIn(0, (screenH - collapsedH).coerceAtLeast(0))
            }
        }

        view.loadHtml(page.html)

        try {
            windowManager.addView(view, params)
            dictionaryPopupView = view
            dictionaryPopupParams = params
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add dictionary popup", e)
            // No window: nothing will ever dismiss() this view, so destroy its
            // WebView (and stop its callbacks) right away instead of leaking
            // the native peer behind an unreachable overlay.
            view.destroy()
        }
    }

    /**
     * Raises the popup while the inline OCR editor is open so the soft keyboard
     * does not cover it, and restores the original position when editing ends.
     *
     * An accessibility overlay window is laid out at an absolute y, so the
     * keyboard (a separate system window) is drawn straight over it. The IME's
     * top edge is read from the accessibility window list — the same
     * [AccessibilityWindowInfo.TYPE_INPUT_METHOD] window the debug inspector
     * prints — and the popup is moved so its bottom sits just above it. The
     * keyboard window appears a fraction after focus, so the position is
     * re-evaluated on a short delay and on every window change (see
     * [onAccessibilityEvent]).
     */
    private fun setPopupEditMode(editing: Boolean) {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        if (editing) {
            if (!popupEditing) popupEditBaseY = params.y
            popupEditing = true
            updatePopupImeLift()
            mainHandler.postDelayed({ updatePopupImeLift() }, IME_SETTLE_MS)
            mainHandler.postDelayed({ updatePopupImeLift() }, IME_SETTLE_MS * 2)
        } else {
            if (!popupEditing) return
            popupEditing = false
            val base = popupEditBaseY
            popupEditBaseY = null
            if (base != null && params.y != base) {
                params.y = base
                updatePopupLayout(view, params)
            }
        }
    }

    /**
     * Moves the popup up for the keyboard (if it is visible), relative to the
     * position it had when editing started so repeated calls never compound.
     */
    private fun updatePopupImeLift() {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        if (!popupEditing) return
        val base = popupEditBaseY ?: return
        val imeTop = popupImeTopPx()
        val lift = if (imeTop != null) {
            ((base + params.height) - imeTop).coerceAtLeast(0)
        } else {
            0
        }
        val newY = (base - lift).coerceAtLeast(0)
        if (newY == params.y) return
        params.y = newY
        updatePopupLayout(view, params)
    }

    /** Screen-y of the soft keyboard's top edge, or null when it is not shown. */
    private fun popupImeTopPx(): Int? {
        val windowList = runCatching { windows }.getOrNull() ?: return null
        val bounds = Rect()
        for (window in windowList) {
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            runCatching { window.getBoundsInScreen(bounds) }
            if (bounds.height() > 0 && bounds.top > 0) return bounds.top
        }
        return null
    }

    /**
     * Header drag. Floating windows move freely; bottom sheets resize from the
     * top edge. Dragging a sheet down to roughly the OCR-field height snaps to
     * the hidden (sentence-only) state and lowers further to close.
     */
    private fun handlePopupDrag(deltaX: Int, deltaY: Int) {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        val screenH = cachedScreenHeight()
        if (popupStyle() == POPUP_STYLE_BOTTOM_SHEET) {
            val baseY = popupDragBaseY ?: params.y.also { popupDragBaseY = it }
            val raw = (screenH - baseY) - deltaY
            if (raw == popupDragSheetHeight) return
            popupDragSheetHeight = raw
            trackPopupDragVelocity((baseY + deltaY).toFloat())
            val collapsedH = view.collapsedHeightPx()
            val hideZone = dragHideEnabled() && raw <= collapsedH + dpInt(HIDE_SNAP_DP)
            view.setCollapsed(hideZone)
            val newHeight: Int
            val newY: Int
            if (hideZone) {
                // Pin the sheet at sentence height but slide it down, so lowering
                // past the sentence row reads as "keep going to close".
                val sink = (collapsedH - raw).coerceAtLeast(0)
                newHeight = collapsedH
                newY = (screenH - collapsedH) + sink
            } else {
                newHeight = raw.coerceIn(dpInt(HEADER_MIN_DP), (screenH * SHEET_MAX_FRAC).toInt())
                newY = screenH - newHeight
            }
            if (newHeight == params.height && newY == params.y) return
            params.height = newHeight
            params.y = newY
        } else {
            val baseX = popupDragBaseX ?: params.x.also { popupDragBaseX = it }
            val baseY = popupDragBaseY ?: params.y.also { popupDragBaseY = it }
            val newX = baseX + deltaX
            val newY = baseY + deltaY
            if (newX == params.x && newY == params.y) return
            params.x = newX
            params.y = newY
        }
        updatePopupLayout(view, params)
    }

    /**
     * Exponential-moving-average of the grabber's screen-y velocity, used to
     * tell a flick (dismiss) apart from a slow resize. [currentY] is the top
     * edge implied by the drag delta.
     */
    private fun trackPopupDragVelocity(currentY: Float) {
        val now = System.nanoTime()
        val last = popupLastDragTime
        popupLastDragTime = now
        if (last == 0L) {
            popupLastDragY = currentY
            return
        }
        val dt = (now - last) / 1_000_000_000f
        if (dt <= 0f) return
        val instant = (currentY - popupLastDragY) / dt
        popupLastDragY = currentY
        popupDragVelocity = popupDragVelocity * 0.7f + instant * 0.3f
    }

    /**
     * Finalises a header drag. The sheet behaves like a normal bottom sheet:
     * a deliberate fast downward swipe dismisses it, while a slow drag only
     * resizes it (dragged below the minimum it pops back rather than closing).
     * Releasing at the sentence height snaps to the hidden state when that is
     * enabled, otherwise back to the minimum size.
     */
    private fun handlePopupDragEnd() {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        val screenH = cachedScreenHeight()
        if (popupStyle() == POPUP_STYLE_BOTTOM_SHEET) {
            val raw = popupDragSheetHeight
            val collapsedH = view.collapsedHeightPx()
            val hideEnabled = dragHideEnabled()
            val distance = view.height - raw
            val velocity = popupDragVelocity
            val swipeDismiss = distance > dpInt(SHEET_DISMISS_DIST_DP) &&
                velocity > SHEET_DISMISS_VELOCITY
            if (swipeDismiss) {
                dismissDictionaryPopup()
                return
            }
            when {
                hideEnabled && raw <= collapsedH + dpInt(HIDE_SNAP_DP) -> {
                    popupCollapsed = true
                    view.setCollapsed(true)
                    params.height = collapsedH
                    params.y = screenH - collapsedH
                }
                else -> {
                    popupCollapsed = false
                    view.setCollapsed(false)
                    val h = raw.coerceIn(dpInt(SHEET_MIN_DP), (screenH * SHEET_MAX_FRAC).toInt())
                    params.height = h
                    params.y = screenH - h
                    popupExpandedHeight = h
                    prefs().edit()
                        .putFloat(KEY_POPUP_SHEET_HEIGHT, h.toFloat() / screenH)
                        .apply()
                }
            }
            updatePopupLayout(view, params)
        }
        popupDragBaseX = null
        popupDragBaseY = null
        popupDragSheetHeight = 0
        popupDragVelocity = 0f
    }

    /** Grabber tap: hide/show the WebView, keeping only the sentence section. */
    private fun togglePopupCollapsed() {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        val screenH = cachedScreenHeight()
        val collapsedH = view.collapsedHeightPx()
        val collapse = !popupCollapsed
        view.setCollapsed(collapse)
        popupCollapsed = collapse
        val h = if (collapse) collapsedH else popupExpandedHeight
        params.height = h
        if (popupStyle() == POPUP_STYLE_BOTTOM_SHEET) {
            params.y = screenH - h
        } else {
            params.y = params.y.coerceIn(0, (screenH - h).coerceAtLeast(0))
        }
        updatePopupLayout(view, params)
    }

    /** Bottom-edge resize for the floating window (disabled by the lock setting). */
    private fun handleFloatingResize(deltaX: Int, deltaY: Int) {
        val view = dictionaryPopupView ?: return
        val params = dictionaryPopupParams ?: return
        if (popupStyle() == POPUP_STYLE_BOTTOM_SHEET) return
        if (popupCollapsed) return
        if (prefs().getBoolean(KEY_POPUP_FLOAT_LOCK, false)) return
        val screenW = cachedScreenWidth()
        val screenH = cachedScreenHeight()
        val baseW = popupDragBaseWidth ?: params.width.also { popupDragBaseWidth = it }
        val baseH = popupDragBaseHeight ?: params.height.also { popupDragBaseHeight = it }
        val newW = (baseW + deltaX).coerceIn(dpInt(FLOAT_MIN_WIDTH_DP), screenW)
        val newH = (baseH + deltaY)
            .coerceIn(dpInt(FLOAT_MIN_HEIGHT_DP), (screenH * FLOAT_MAX_FRAC).toInt())
        val newX = params.x.coerceIn(0, (screenW - newW).coerceAtLeast(0))
        val newY = params.y.coerceIn(0, (screenH - newH).coerceAtLeast(0))
        if (newW == params.width && newH == params.height &&
            newX == params.x && newY == params.y
        ) {
            return
        }
        params.width = newW
        params.height = newH
        params.x = newX
        params.y = newY
        updatePopupLayout(view, params)
    }

    /** Persists the floating window size chosen with the bottom handle. */
    private fun handleFloatingResizeEnd() {
        val params = dictionaryPopupParams ?: return
        if (popupStyle() != POPUP_STYLE_BOTTOM_SHEET) {
            popupExpandedWidth = params.width
            popupExpandedHeight = params.height
            val screenW = cachedScreenWidth()
            val screenH = cachedScreenHeight()
            prefs().edit()
                .putFloat(KEY_POPUP_FLOAT_WIDTH, params.width.toFloat() / screenW)
                .putFloat(KEY_POPUP_FLOAT_HEIGHT, params.height.toFloat() / screenH)
                .apply()
        }
        popupDragBaseWidth = null
        popupDragBaseHeight = null
    }

    /**
     * Coalesces touch-move layout updates to at most one [WindowManager]
     * relayout per display frame. Touch events arrive faster than frames and
     * each relayout re-measures the whole WebView inside the window, so
     * committing every move made dragging feel laggy; instead the latest
     * params are latched and applied once the next frame is ready.
     */
    private fun updatePopupLayout(view: View, params: WindowManager.LayoutParams) {
        if (pendingPopupView !== view) {
            pendingPopupView = view
            pendingPopupParams = params
        }
        pendingPopupView = view
        pendingPopupParams = params
        if (relayoutPosted) return
        relayoutPosted = true
        Choreographer.getInstance().postFrameCallback(relayoutFrameCallback)
    }

    private val relayoutFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            relayoutPosted = false
            val view = pendingPopupView ?: return
            val params = pendingPopupParams ?: return
            pendingPopupView = null
            pendingPopupParams = null
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    /** Cancels any latched relayout and applies no more updates. */
    private fun cancelPendingPopupLayout() {
        pendingPopupView = null
        pendingPopupParams = null
        relayoutPosted = false
    }

    /**
     * Looks a word up from the start character the user picked on the OCR field.
     * The engine returns the matched span, which [DictionaryPopupView] then
     * highlights (Yomitan behaviour: the user chooses the start, the dictionary
     * chooses the end). Debounced so dragging the picker stays smooth; the
     * result replaces the current page (it is not pushed onto the back-stack).
     *
     * [plainAnchor] indexes the bare main text of the whole block, so the
     * readings never reach the dictionary no matter which form the field is
     * showing. The lookup — and the Anki `{sentence}` data — cover the
     * **sentence containing the anchor** ([popupSentences]), not the rest of
     * the balloon: the popup reads one sentence at a time.
     */
    private fun scheduleLookup(plainAnchor: Int) {
        if (plainAnchor < 0 || plainAnchor >= popupPlainSentence.length) return
        val index = SentenceSplitter.sentenceIndexAt(popupSentences, plainAnchor)
        val range = popupSentences.getOrNull(index)
        popupSentenceIndex = index
        val sentenceStart = range?.first ?: 0
        val sentenceEnd = ((range?.last ?: popupPlainSentence.length - 1) + 1)
            .coerceAtMost(popupPlainSentence.length)
        // The trim slider's window — characters the user chopped off the
        // current sentence's ends — narrows the read unit for both the lookup
        // and the Anki `{sentence}` data. It always belongs to the sentence
        // the popup shows (it resets on every sentence/passage change).
        val start = (sentenceStart + popupTrimLead).coerceAtMost(sentenceEnd)
        val end = (sentenceEnd - popupTrimTrail).coerceAtLeast(start)
        val remainder = popupPlainSentence.substring(
            plainAnchor.coerceIn(start, (end - 1).coerceAtLeast(start)),
            end
        )
        if (remainder.isBlank()) return
        val sentenceText = popupPlainSentence.substring(start, end)
        val furigana = popupFurigana
        val sentenceFurigana = if (furigana?.hasFurigana == true) {
            FuriganaSentence.slice(furigana, start, end).annotated
        } else {
            ""
        }
        selectionLookupJob?.cancel()
        selectionLookupJob = ocrScope.launch {
            delay(SELECTION_DEBOUNCE_MS)
            try {
                val view = dictionaryPopupView ?: return@launch
                // Ignore a result whose anchor is no longer the picked one
                // (-1 means the text was just edited and is awaiting an anchor).
                val current = view.currentOcrAnchor()
                if (current >= 0 && current != plainAnchor) return@launch
                val page = buildResultsHtml(remainder, sentenceText, sentenceFurigana)
                view.replaceHtml(page.html)
                view.showOcrWord(plainAnchor, page.matchedLength)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Word lookup failed", e)
            }
        }
    }

    /**
     * Applies the popup trim slider's window — [lead]/[trail] characters
     * chopped off the displayed sentence's start/end, in the sentence's own
     * coordinates — and re-anchors the lookup. The view has already
     * re-rendered its preview and kept the picked word when it survived; an
     * anchor that was chopped away (or none) re-anchors on the first
     * word-worthy character of the kept text.
     */
    private fun handlePopupTrim(lead: Int, trail: Int) {
        val range = popupSentences.getOrNull(popupSentenceIndex)
        val unitLen = range?.let { it.last - it.first + 1 } ?: popupPlainSentence.length
        popupTrimLead = lead.coerceIn(0, unitLen)
        popupTrimTrail = trail.coerceIn(0, unitLen - popupTrimLead)
        val start = (range?.first ?: 0) + popupTrimLead
        val end = (((range?.last ?: (popupPlainSentence.length - 1)) + 1) - popupTrimTrail)
            .coerceAtMost(popupPlainSentence.length)
        val anchor = currentPopupAnchor()
        if (anchor in start until end.coerceAtLeast(start + 1)) {
            scheduleLookup(anchor)
        } else {
            val trimmed = popupPlainSentence.substring(start, end.coerceAtLeast(start + 1))
            scheduleLookup(start + JapaneseText.firstJapaneseIndex(trimmed))
        }
    }

    /**
     * Steps the popup's sentence unit ([delta] -1/+1): swaps the displayed
     * sentence slice and re-anchors the lookup at the new sentence's first
     * word-worthy character. No-op at either end.
     */
    private fun stepPopupSentence(delta: Int) {
        val view = dictionaryPopupView ?: return
        val index = popupSentenceIndex + delta
        if (index < 0 || index >= popupSentences.size) return
        val passage = popupFurigana ?: FuriganaSentence.plain(popupPlainSentence)
        popupSentenceIndex = index
        // The trim window belongs to the sentence it was set on.
        popupTrimLead = 0
        popupTrimTrail = 0
        applyPopupSentenceView(view, index, passage)
        val range = popupSentences[index]
        val start = JapaneseText.firstJapaneseIndex(
            popupPlainSentence.substring(range)
        )
        if (start < (range.last - range.first + 1)) {
            scheduleLookup(range.first + start)
        }
    }

    /**
     * Puts sentence [index] of the popup's passage in the OCR field: the whole
     * passage when there is nothing to navigate (single sentence / plain text),
     * otherwise the sentence's slice with the chevrons shown per position.
     */
    private fun applyPopupSentenceView(
        view: DictionaryPopupView,
        index: Int,
        passage: FuriganaSentence
    ) {
        val range = popupSentences.getOrNull(index)
        if (popupSentences.size <= 1 || range == null) {
            view.setOcrText(passage, app.ocrEngineManager.isFuriganaShowEnabled())
            return
        }
        val slice = FuriganaSentence.slice(passage, range.first, range.last + 1)
        view.showOcrSentence(
            slice,
            range.first,
            canPrev = index > 0,
            canNext = index < popupSentences.lastIndex,
            showFurigana = app.ocrEngineManager.isFuriganaShowEnabled()
        )
    }

    /**
     * The popup's picked word start in bare-text coordinates, or -1 when there
     * is nothing picked (which is also how an edit asks for a fresh lookup).
     */
    private fun currentPopupAnchor(): Int = dictionaryPopupView?.currentOcrAnchor() ?: -1

    /** After an edit: re-anchor at the first word-worthy character and look up. */
    private fun scheduleEditedLookup(text: String) {
        // The user has taken over the text, so whatever readings were in it are
        // no longer trustworthy: the field drops back to plain text (see
        // OcrSelectionView.commitEdit) and the readings leave the Anki sentence
        // too. Pattern-stripping is the only option here — this text has no
        // build-time provenance left — so it runs in the user's bracket style.
        popupFurigana = null
        popupPlainSentence =
            FuriganaCleanup.stripAnnotations(text, app.ocrEngineManager.furiganaBrackets())
        // The edited text is the passage now: re-derive its sentence units
        // (it may still hold several sentences), and put the anchored one in
        // the field. The trim window is gone with the text it trimmed.
        popupTrimLead = 0
        popupTrimTrail = 0
        popupSentences = SentenceSplitter.split(popupPlainSentence)
        popupBlockText = popupPlainSentence
        val anchor = JapaneseText.firstJapaneseIndex(popupPlainSentence)
        popupSentenceIndex = SentenceSplitter.sentenceIndexAt(popupSentences, anchor)
        dictionaryPopupView?.let { view ->
            applyPopupSentenceView(
                view,
                popupSentenceIndex,
                FuriganaSentence.plain(popupPlainSentence)
            )
        }
        scheduleLookup(anchor)
    }

    /**
     * Shows the Anki card that duplicates the tapped entry (the ADDED
     * note-card icon) as a sub-page of the popup WebView, pushed onto the
     * back-stack so the header back button returns to the results. Stays put
     * (with a toast) when Anki has no matching card.
     */
    private fun showDuplicateCard(entryIndex: Int, formatIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        ocrScope.launch {
            val card = runCatching {
                app.ankiManager.findDuplicateCard(
                    entry, formatIndex, popupNoteContext(popupQuery)
                )
            }.getOrNull()
            if (popupResults.getOrNull(entryIndex) !== entry) return@launch
            if (card == null) {
                toast("No duplicate card found")
                return@launch
            }
            val theme = popupPageTheme()
            val html = withContext(Dispatchers.Default) {
                val anki = app.ankiManager.settings.value
                DuplicateCardPageBuilder.build(
                    record = card.record,
                    previewFields = if (anki.previewUseDefault) {
                        emptyList()
                    } else {
                        anki.previewFields
                    },
                    media = card.media,
                    dark = theme.dark,
                    backgroundHex = theme.backgroundHex,
                    textHex = theme.textHex,
                    mutedHex = theme.mutedHex
                )
            }
            if (popupResults.getOrNull(entryIndex) !== entry) return@launch
            dictionaryPopupView?.showDebug(html)
        }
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
            patchPopupAnki(entry, entryIndex, AnkiButtonRenderer.Button(
                formatIndex,
                AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
                format.name,
                format.icon,
                addAnyway = null
            ))
            val source = if (shouldPromptSource(inApp = false)) {
                awaitSourceInput() ?: run {
                    patchPopupAnki(entry, entryIndex, AnkiButtonRenderer.Button(
                        formatIndex,
                        prior ?: AnkiButtonState(formatIndex, ButtonMode.UNKNOWN, false, null),
                        format.name,
                        format.icon,
                        addAnyway = prior?.addAnyway
                    ))
                    return@launch
                }
            } else {
                ""
            }
            if (source.isNotBlank()) app.ankiManager.rememberLastSource(source)
            try {
                val result = app.ankiManager.addEntry(
                    entry,
                    formatIndex,
                    popupNoteContext(query).copy(source = source)
                )
                completePopupAnkiAdd(entry, entryIndex, formatIndex, format, prior, result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Anki add failed", e)
                patchPopupAnki(entry, entryIndex, AnkiButtonRenderer.Button(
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
        format: AnkiCardFormat,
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
                putPopupAnki(entryIndex, AnkiButtonRenderer.Button(
                    formatIndex,
                    AnkiButtonState(formatIndex, mode, false, anyway),
                    format.name,
                    format.icon,
                    addAnyway = anyway
                ))
            }
            is AnkiAddResult.Error -> {
                val restored = if (prior != null) {
                    AnkiButtonRenderer.Button(
                        formatIndex, prior, format.name, format.icon,
                        addAnyway = prior.addAnyway
                    )
                } else {
                    AnkiButtonRenderer.Button(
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
        patchPopupAnki(entry, entryIndex, AnkiButtonRenderer.Button(
            formatIndex,
            AnkiButtonState(formatIndex, ButtonMode.LOADING, false, null),
            format.name,
            format.icon,
            addAnyway = null
        ))
        val audio = ocrScope.async { app.ankiManager.fetchAnkiAudio(entry, format) }
        pendingAnkiScreenshot = PendingPopupScreenshot(
            entry, entryIndex, formatIndex, prior, popupQuery, audio,
            popupSentenceFurigana, popupSource, popupBlockText
        )
        // Hide the popup dictionary while the region picker is up so it never
        // obscures the screen being captured (it is restored/closed after).
        hidePopupForSelectionOverlay()
        showSelectionOverlay(
            onConfirm = { rect -> finishPopupScreenshotFlow(rect) },
            onCancel = ::cancelPopupScreenshotFlow,
            showFullScreenshotButton = true,
            onFullScreenshot = { finishPopupScreenshotFlow(null) }
        )
    }

    /** Selection cancelled: drop the flow, restore the pre-tap button, stay silent. */
    private fun cancelPopupScreenshotFlow() {
        val pending = pendingAnkiScreenshot
        pendingAnkiScreenshot = null
        pending?.audio?.cancel()
        dismissSelectionOverlay()
        restorePopupAfterSelectionOverlay()
        if (pending != null) restorePopupButton(pending)
    }

    /** Restores a pending popup add's button to its pre-tap state. */
    private fun restorePopupButton(pending: PendingPopupScreenshot) {
        val format = app.ankiManager.settings.value.cardFormats
            .getOrNull(pending.formatIndex) ?: return
        val restored = if (pending.prior != null) {
            AnkiButtonRenderer.Button(
                pending.formatIndex, pending.prior, format.name, format.icon,
                addAnyway = pending.prior.addAnyway
            )
        } else {
            AnkiButtonRenderer.Button(
                pending.formatIndex,
                AnkiButtonState(pending.formatIndex, ButtonMode.UNKNOWN, false, null),
                format.name,
                format.icon,
                addAnyway = null
            )
        }
        patchPopupAnki(pending.entry, pending.entryIndex, restored)
    }

    /**
     * Region ([rect], or null for a full-screen capture) confirmed: capture,
     * crop, encode, restore/close the popup, then prompt for a source (when
     * enabled) before creating the card with audio + screenshot.
     */
    private fun finishPopupScreenshotFlow(rect: Rect?) {
        val pending = pendingAnkiScreenshot
        pendingAnkiScreenshot = null
        if (pending == null) {
            dismissSelectionOverlay()
            return
        }
        dismissSelectionOverlay()
        ocrScope.launch {
            var upload: ScreenshotUpload? = null
            hideOverlaysForScreenshotCapture()
            try {
                val frame = captureScreenFrame()
                if (frame != null) {
                    val cropRect = rect?.let { selectionToFrameRect(it) }
                        ?: Rect(0, 0, frame.width, frame.height)
                    val crop = cropToScreenshot(frame, cropRect)
                    if (crop != null) {
                        val screenshotSettings = app.ankiManager.settings.value
                        // Encode BEFORE recycling the frame: a full-size crop of
                        // an immutable frame is the *same object*
                        // (`Bitmap.createBitmap` returns its source when the
                        // subset is the whole bitmap — see the `!isMutable() &&
                        // x==0 && y==0` shortcut in Bitmap.java), so recycling
                        // the frame first recycled the crop too, and
                        // `compress()` then threw "Can't compress a recycled
                        // bitmap", which `encodeScreenshot` swallowed into a
                        // null upload — the card was created with no
                        // `{screenshot}` and nothing said why.
                        upload = encodeScreenshot(
                            crop,
                            screenshotSettings.screenshotFormat,
                            screenshotSettings.screenshotQuality
                        )
                        // Only the copy is ours to free; an aliased frame is
                        // freed below.
                        if (crop !== frame) crop.recycle()
                    }
                    frame.recycle()
                }
                // The add still proceeds without a screenshot (as it always has),
                // so say so rather than letting the missing image look like the
                // user never pressed the button.
                if (upload == null) {
                    Log.w(TAG, "Screenshot produced no upload; adding without {screenshot}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Screenshot capture failed", e)
            } finally {
                if (closePopupForAnkiScreenshot()) {
                    // Close the dictionary instead of restoring it.
                    dismissDictionaryPopup()
                    restoreSideTabAndDebugAfterCapture()
                } else {
                    restoreOverlaysAfterScreenshotCapture()
                }
            }
            proceedPopupAdd(pending, upload)
        }
    }

    /**
     * After the (optional) screenshot step: prompt for a source when enabled,
     * then create the card with the audio that downloaded while the selection
     * UI was open. A cancelled source prompt aborts the add and restores the
     * pre-tap button.
     */
    private suspend fun proceedPopupAdd(
        pending: PendingPopupScreenshot,
        upload: ScreenshotUpload?
    ) {
        val source = if (
            shouldPromptSource(
                inApp = false,
                detectedSource = pending.source?.sourceLabel.orEmpty()
            )
        ) {
            awaitSourceInput() ?: run {
                restorePopupButton(pending)
                return
            }
        } else {
            ""
        }
        if (source.isNotBlank()) app.ankiManager.rememberLastSource(source)
        try {
            // The audio download ran during the selection UI; awaiting it here
            // only blocks when it outlasted the capture. A failed download is
            // an audio miss; a cancelled coroutine is not.
            val audio = try {
                pending.audio.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            val format = app.ankiManager.settings.value.cardFormats
                .getOrNull(pending.formatIndex) ?: return
            val result = app.ankiManager.addEntry(
                pending.entry,
                pending.formatIndex,
                popupNoteContext(
                    pending.query,
                    pending.sentenceWithFurigana,
                    pending.source,
                    pending.blockText
                ).copy(source = source),
                prefetchedAudio = audio,
                screenshot = upload
            )
            completePopupAnkiAdd(
                pending.entry, pending.entryIndex, pending.formatIndex,
                format, pending.prior, result
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Anki add failed", e)
            val format = app.ankiManager.settings.value.cardFormats
                .getOrNull(pending.formatIndex)
            if (format != null) {
                patchPopupAnki(pending.entry, pending.entryIndex,
                    AnkiButtonRenderer.Button(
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

    /** Puts one popup button cell (state map) and patches it in place. */
    private fun putPopupAnki(
        entryIndex: Int,
        button: AnkiButtonRenderer.Button
    ) {
        val cells = popupAnkiStates[entryIndex].orEmpty().toMutableList()
        val cell = AnkiButtonState(button.formatIndex, button.state.mode, false, button.state.addAnyway)
        val at = cells.indexOfFirst { it.formatIndex == button.formatIndex }
        if (at >= 0) cells[at] = cell else cells.add(cell)
        popupAnkiStates = popupAnkiStates + (entryIndex to cells)
        dictionaryPopupView?.patchAnkiButton(
            entryIndex, button.formatIndex,
            AnkiButtonRenderer.renderButton(entryIndex, button)
        )
    }

    /** Patches one popup button in place (identity-guarded, no reload). */
    private fun patchPopupAnki(
        entry: LookupResult,
        entryIndex: Int,
        button: AnkiButtonRenderer.Button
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
                    AudioButtonRenderer.AudioPlayState.LOADING
                )
                val ok = app.audioManager.play(expression, reading)
                setPopupAudioState(
                    entry, entryIndex,
                    if (ok) {
                        AudioButtonRenderer.AudioPlayState.IDLE
                    } else {
                        toast(app.audioManager.lastError.value ?: "No audio found")
                        app.audioManager.clearError()
                        AudioButtonRenderer.AudioPlayState.ERROR
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Audio play failed", e)
                setPopupAudioState(
                    entry, entryIndex,
                    AudioButtonRenderer.AudioPlayState.ERROR
                )
                toast("Audio failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Updates one popup entry's audio state and patches its button in place. */
    private fun setPopupAudioState(
        entry: LookupResult,
        entryIndex: Int,
        state: AudioButtonRenderer.AudioPlayState
    ) {
        if (popupResults.getOrNull(entryIndex) !== entry) return
        popupAudioStates = popupAudioStates + (entryIndex to state)
        dictionaryPopupView?.patchAudioButton(
            entryIndex,
            AudioButtonRenderer.renderButton(entryIndex, state)
        )
    }

    /**
     * Shows the per-source audio debug view for a popup entry (pushed onto
     * the popup back-stack; header back returns to the results). The debug
     * button throbs while the page resolves; on success the page swaps, on
     * failure the button is restored and a toast explains.
     */
    private fun showAudioDebug(entryIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        dictionaryPopupView?.patchAudioDebugButton(
            entryIndex,
            AudioButtonRenderer.renderDebugButton(entryIndex, true)
        )
        ocrScope.launch {
            try {
                val expression = entry.term.expression.ifEmpty { entry.matched }
                val reading = entry.term.reading.ifEmpty { expression }
                val startMs = android.os.SystemClock.elapsedRealtime()
                val debugSources = withContext(Dispatchers.Default) {
                    app.audioManager.getDebugSources(expression, reading)
                }
                val resolvedMs = android.os.SystemClock.elapsedRealtime() - startMs
                val theme = popupPageTheme()
                val html = AudioDebugPageBuilder.build(
                    expression, reading, entryIndex, debugSources,
                    darkMode = theme.dark, backgroundColor = theme.backgroundHex,
                    resolvedMs = resolvedMs
                )
                dictionaryPopupView?.showDebug(html)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Audio debug failed", e)
                if (popupResults.getOrNull(entryIndex) === entry) {
                    dictionaryPopupView?.patchAudioDebugButton(
                        entryIndex,
                        AudioButtonRenderer.renderDebugButton(entryIndex, false)
                    )
                }
                toast("Audio debug failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    /**
     * Plays one debug-view recording for a popup entry.
     */
    private fun handleAudioDebugPlay(entryIndex: Int, sourceId: String, urlIndex: Int) {
        val entry = popupResults.getOrNull(entryIndex) ?: return
        val type = AudioSourceType.fromId(sourceId) ?: return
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
            } catch (e: CancellationException) {
                throw e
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
    private fun navigatePopupTo(term: String) {
        val view = dictionaryPopupView ?: return
        ocrScope.launch {
            try {
                val page = buildResultsHtml(term)
                view.loadHtml(page.html)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Popup lookup failed", e)
            }
        }
    }

    /** Applies the floating-window size lock to an open popup (Settings toggle). */
    fun setPopupResizeLocked(locked: Boolean) {
        dictionaryPopupView?.setResizeEnabled(!locked)
    }

    /** Applies the outline toggle to an open popup (Settings toggle). */
    fun setPopupOutlineEnabled(enabled: Boolean) {
        dictionaryPopupView?.setOutlineEnabled(enabled)
    }

    /**
     * Opens the popup on a fixed sample passage with no OCR, no selection
     * overlay and no capture — the Settings → Popup dictionary preview. It goes
     * through the same lookup and the same [showDictionaryPopup] an OCR lookup
     * uses, so what appears on screen is exactly what a real lookup produces
     * (the "hidden at start" setting included, since that is read here too).
     *
     * Without an anchor the popup lands centred, and the sentence field holds
     * the sample itself, so the grabber tap and the word-picking work the same
     * way they do over a manga page.
     */
    fun showSamplePopup() {
        ocrScope.launch {
            val sentence = samplePassage()
            // No reader is in the foreground here, so there is no source to
            // detect — and a stale one from an earlier lookup would stamp the
            // wrong manga on a card added from this preview.
            popupSource = null
            val lookupStart = JapaneseText.firstJapaneseIndex(sentence.plain)
            val page = try {
                buildResultsHtml(
                    sentence.plain.substring(lookupStart),
                    furiganaSuffixAt(sentence, lookupStart)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Sample popup failed", e)
                toast("Dictionary lookup failed: ${e.message ?: "unknown error"}")
                return@launch
            }
            showDictionaryPopup(sentence, page, lookupStart, null)
        }
    }

    /**
     * The sample passage as the OCR path would have produced it: a vertical
     * manga column plus the furigana beside it, run through [FuriganaCleanup]
     * against the real dictionaries.
     *
     * Fabricated lines rather than a hand-written annotated string on purpose —
     * the kana toggle in the popup only proves something if the sentence came
     * out of the same geometry + dictionary attach a real lookup uses, and a
     * hard-coded `漫画(まんが)` would skip all of it.
     *
     * The boxes use the same vertical convention the cleanup's own tests use
     * (a 60px column of 100px cells, its furigana 30px wide parked 5px to the
     * right), so the furigana spans both cells — exactly 漫画 — and clears the
     * furigana-pair test the way real detector output does.
     *
     * One word, not a sentence: the engine anchors at the start of what it is
     * given and returns shorter matches too, so previewing 漫画を読む would put
     * a common particle like を on top and make it look like the wrong word was
     * looked up.
     */
    private suspend fun samplePassage(): FuriganaSentence {
        val dictionary = app.dictionaryManager
        if (dictionary.dictionaries.value.isEmpty()) {
            dictionary.importFromZipDir(File(getExternalFilesDir(null), "dictionaries"))
        }
        return FuriganaCleanup.clean(
            lines = listOf(
                OcrLine(OcrBox(0, 0, 60, 200), SAMPLE_PASSAGE),
                OcrLine(OcrBox(65, 0, 95, 200), SAMPLE_READING),
            ),
            vertical = true,
            dictionary = DictionaryFuriganaDictionary(dictionary),
            brackets = app.ocrEngineManager.furiganaBrackets(),
        )
    }

    private fun dismissDictionaryPopup() {
        selectionLookupJob?.cancel()
        selectionLookupJob = null
        popupAnkiJob?.cancel()
        popupAnkiJob = null
        popupAnkiGen++
        popupAnkiStates = emptyMap()
        // The shown page is gone; letting the results/query/source/audio states
        // survive ties the next popup's add flow to a page it never showed (the
        // entry indices belong to a different lookup).
        popupResults = emptyList()
        popupQuery = ""
        popupSource = null
        popupAudioStates = emptyMap()
        popupFurigana = null
        popupPlainSentence = ""
        popupSentences = emptyList()
        popupSentenceIndex = 0
        popupTrimLead = 0
        popupTrimTrail = 0
        popupBlockText = ""
        popupSentenceFurigana = ""
        popupHiddenForScreenshot = false
        popupCollapsed = false
        popupEditing = false
        popupEditBaseY = null
        popupDragBaseX = null
        popupDragBaseY = null
        popupDragBaseWidth = null
        popupDragBaseHeight = null
        popupDragSheetHeight = 0
        cancelPendingPopupLayout()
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
        applySideTabMode(SideTabView.Mode.OCR)
        restoreSideTabAfterOverlay()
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

    /**
     * Settings → Debug → side-tab long press. Applies to the handle that is
     * already on screen, so flipping it takes effect without waiting for the
     * service (or the tab) to be re-created.
     */
    fun setSideTabLongPressEnabled(enabled: Boolean) {
        sideTabView?.longPressEnabled = enabled
    }

    /** Whether the side tab's long press opens the source preview. */
    private fun isSideTabLongPressOn(): Boolean =
        prefs().getBoolean(KEY_DEBUG_SIDE_TAB_LONG_PRESS, false)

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
            onDetectSource = { runDebugSourceDetection() },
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

/**
 * Debug-only: runs a source detection from the inspector and reports what it
     * found in the accessibility toast.
     *
     * Lives here rather than in Settings → Integrations because that probe could
     * only ever read a *background* window, and Android returns a null root for
     * anything that is not focused — so it reported "nothing detected" for a
     * perfectly working reader and taught the user that the feature was broken.
     * The inspector is already an overlay on top of the reader, so the window
     * being read is the real foreground one.
     *
     * [detectSource] is the production entry point, unchanged: this is a way to
     * *trigger* it, not a parallel implementation that could drift from it.
     *
     * The inspector is torn down for the duration and put back afterwards,
     * because it is 65% of the screen anchored to the bottom and therefore sits
     * directly over the reader's tap point — with it in place, every injected
     * tap landed on the sheet, the reader never toggled its chrome, and the
     * detection burned its whole retry budget before reporting nothing. Same
     * reason the screenshot flow hides the overlays before capturing.
     */
    private fun runDebugSourceDetection() {
        ocrScope.launch {
            val sheetWasOpen = debugSheetRoot != null
            val fabWasVisible = debugFabView != null
            dismissDebugSheet()
            removeDebugFab()
            // Let the window manager actually drop the surfaces before a tap is
            // dispatched, or the first gesture still lands on the departing view.
            delay(DEBUG_OVERLAY_SETTLE_MS)
            val info = detectSource()
            if (fabWasVisible) showDebugFab()
            if (sheetWasOpen) showDebugSheet()
            toast(
                if (info == null || info.isEmpty) {
                    "Source detection: nothing found"
                } else {
                    "Source detection: ${info.summary}"
                }
            )
        }
    }

    /**
     * Debug-only: opens the Anki `{source}` prompt standalone so its layout,
     * IME behaviour and theme can be checked without making a card first.
     * Triggered from Settings → Debug.
     *
     * Deliberately routes through [awaitSourceInput] — the same suspend call
     * the popup add flow uses — so this exercises the production window (focus
     * flags, soft input, theming, cancel/submit wiring) rather than a
     * stand-in. The result is reported, never persisted, so testing cannot
     * overwrite the user's remembered source.
     *
     * No-ops when the service is not bound: the prompt is an overlay window,
     * and the service is the only thing that can own one.
     */
    fun debugShowSourcePrompt() {
        ocrScope.launch {
            val value = awaitSourceInput()
            toast(
                if (value == null) {
                    "Source prompt: cancelled"
                } else {
                    "Source prompt: \"$value\""
                }
            )
        }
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

    /**
     * Active window's node tree and where it came from, skipping our own
     * overlay windows (the focusable sheet would otherwise be the "active
     * window" and the inspector would dump itself).
     *
     * Shared with source detection via [foreignRoot], which documents the
     * fallback and why our own windows have to be skipped.
     */
    private fun activeRoot(): Pair<android.view.accessibility.AccessibilityNodeInfo?, String> =
        foreignRoot()

    private fun prefs() =
        getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private fun showSideTab() {
        if (sideTabView != null) return

        val prefs = prefs()
        // The size preference is the handle's height; the shape picks the width
        // (a slim handle is a third as wide as it is tall).
        val tabHeight = sideTabHeightPx(prefs)
        val shape = sideTabShape(prefs)
        val tabWidth = shape.widthFor(tabHeight)
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()

        val onRightEdge = prefs.getBoolean(KEY_SIDE_TAB_EDGE, true)
        val yFraction = prefs.getFloat(KEY_SIDE_TAB_Y, 0.5f)

        val params = WindowManager.LayoutParams(
            tabWidth,
            tabHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = edgeX(onRightEdge, screenWidth, tabWidth)
            y = ((screenHeight - tabHeight) * yFraction).toInt()
        }

        // Create the remove target first so it layers below the tab.
        ensureRemoveTarget()

        val view = SideTabView(this)
        view.setEdge(onRightEdge)
        view.setShape(shape)
        view.longPressEnabled = isSideTabLongPressOn()
        view.onTap = {
            // The press widened the window for the drag; a tap never runs
            // snapToEdge, so put it back before the tap opens an overlay (or,
            // on a square handle, this is a no-op).
            restSideTabGeometry()
            handleSideTabTap()
        }
        view.onLongPress = {
            restSideTabGeometry()
            showSourcePreview()
        }
        view.onPress = {
            // A dragged handle draws as a circle (see SideTabView), which needs a
            // square window: widen the slim one around the handle's centre while
            // the finger is still resting, and shrink it back on release. Doing
            // it on the first MOVE instead put the window resize between the
            // finger moving and the handle following it. A transparent overlay
            // window still swallows touches within its bounds, so the resting
            // window stays the size of the drawn pill.
            val centerX = params.x + params.width / 2
            if (params.width < tabHeight) {
                params.width = tabHeight
                params.x = centerX - tabHeight / 2
                windowManager.updateViewLayout(view, params)
            }
        }
        view.onDrag = { deltaX, deltaY ->
            if (!sideTabDragging) {
                sideTabDragging = true
                dragBaseX = params.x
                dragBaseY = params.y
                dragScreenW = screenWidth()
                dragScreenH = screenHeight()
            }
            val baseX = dragBaseX ?: params.x
            val baseY = dragBaseY ?: params.y
            params.x = baseX + deltaX
            params.y = baseY + deltaY
            windowManager.updateViewLayout(view, params)
            updateRemoveTargetForDrag(params, dragScreenW, dragScreenH)
        }
        view.onDragEnd = {
            sideTabDragging = false
            dragBaseX = null
            dragBaseY = null
            val remove = removeTargetHot
            hideRemoveTarget()
            if (remove) {
                setSideTabEnabled(false)
                toast("Side tab turned off")
            } else {
                snapToEdge(params, tabHeight, shape)
            }
        }

        try {
            windowManager.addView(view, params)
            sideTabView = view
            sideTabParams = params
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    /** Handle height in px from the size preference (the width follows the shape). */
    private fun sideTabHeightPx(prefs: android.content.SharedPreferences): Int =
        (prefs.getInt(KEY_SIDE_TAB_SIZE, SideTabView.SIZE_DP) *
            resources.displayMetrics.density).toInt()

    private fun sideTabShape(prefs: android.content.SharedPreferences): SideTabView.Shape =
        SideTabView.shapeFor(prefs.getString(KEY_SIDE_TAB_SHAPE, null))

    /**
     * Switches the handle's glyph and sizes the window to suit it.
     *
     * A slim handle is a 1:3 pill carrying only a grabber, and a 3.5dp eye
     * glyph in a 13dp window is not a hide/re-show toggle anyone can hit — so
     * for as long as a selection session is live the handle is the full square
     * again, and goes back to the pill when the session ends. Without this the
     * eye was drawn inside the pill's sliver and the window stayed the drag
     * width after a tap that never became a drag.
     */
    private fun applySideTabMode(mode: SideTabView.Mode) {
        val view = sideTabView ?: return
        val params = sideTabParams ?: return
        view.setMode(mode)
        // The handle decides its own resting width for the glyph it now shows.
        val width = view.restingWidth()
        if (params.width == width) return
        // Grown around the handle's centre, shrunk back flush to its edge.
        val centre = params.x + params.width / 2
        params.width = width
        params.x = if (mode == SideTabView.Mode.OCR) {
            edgeX(view.isOnRightEdge(), screenWidth(), width)
        } else {
            centre - width / 2
        }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    /**
     * Puts the window back to the resting size of the handle currently on
     * screen, without touching its glyph.
     *
     * The press widens the window for the drag; a gesture that ends as a tap or
     * a long press never runs [snapToEdge], so without this the handle would
     * stay in its drag-sized window (a wider, more touch-hungry strip) until
     * something else happened to re-park it.
     */
    private fun restSideTabGeometry() {
        val view = sideTabView ?: return
        val params = sideTabParams ?: return
        val width = view.restingWidth()
        if (params.width == width) return
        params.width = width
        params.x = edgeX(view.isOnRightEdge(), screenWidth(), width)
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    /**
     * Shows the drop target once the dragged tab reaches the upper part of the
     * screen and highlights it while the tab hovers over the circle. Keeping it
     * out of the way until then leaves ordinary edge repositioning uncluttered.
     *
     * Reads the live window bounds: a slim handle is dragged as a widened
     * square, so the hit test has to follow the window, not the resting size.
     */
    private fun updateRemoveTargetForDrag(
        params: WindowManager.LayoutParams,
        screenWidth: Int,
        screenHeight: Int
    ) {
        val centerX = params.x + params.width / 2f
        val centerY = params.y + params.height / 2f
        if (centerY > screenHeight * REMOVE_TARGET_REVEAL_FRAC) {
            hideRemoveTarget()
            return
        }
        showRemoveTarget()
        val targetSize = dpInt(RemoveTargetView.SIZE_DP)
        val targetCx = screenWidth / 2f
        val targetCy = dpInt(RemoveTargetView.MARGIN_DP) + targetSize / 2f
        val dx = centerX - targetCx
        val dy = centerY - targetCy
        val distance = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val hot = distance <= targetSize / 2f * REMOVE_TARGET_HOT_FACTOR
        if (hot != removeTargetHot) {
            removeTargetHot = hot
            removeTargetView?.setHot(hot)
        }
    }

    private fun ensureRemoveTarget() {
        if (removeTargetView != null) return
        val size = dpInt(RemoveTargetView.SIZE_DP)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dpInt(RemoveTargetView.MARGIN_DP)
        }
        val view = RemoveTargetView(this)
        view.visibility = View.GONE
        try {
            windowManager.addView(view, params)
            removeTargetView = view
            removeTargetParams = params
        } catch (_: Exception) {
            // no-op: overlay window could not be created
        }
    }

    /** Makes the target visible; on the first reveal it is raised above the tab. */
    private fun showRemoveTarget() {
        if (removeTargetShown) return
        ensureRemoveTarget()
        val view = removeTargetView ?: return
        bringRemoveTargetToFront()
        view.setHot(false)
        view.visibility = View.VISIBLE
        removeTargetHot = false
        removeTargetShown = true
    }

    private fun hideRemoveTarget() {
        if (!removeTargetShown) return
        removeTargetView?.setHot(false)
        removeTargetView?.visibility = View.GONE
        removeTargetHot = false
        removeTargetShown = false
    }

    /**
     * Re-adds the target so it sits above the (possibly active) selection
     * overlay. The dragged tab window is untouched, so the gesture continues.
     */
    private fun bringRemoveTargetToFront() {
        val view = removeTargetView ?: return
        val params = removeTargetParams ?: return
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
            return
        }
        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
            removeTargetView = null
            removeTargetParams = null
        }
    }

    private fun removeRemoveTarget() {
        removeTargetView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        removeTargetView = null
        removeTargetParams = null
        removeTargetShown = false
        removeTargetHot = false
    }

    private fun snapToEdge(
        params: WindowManager.LayoutParams,
        tabHeight: Int,
        shape: SideTabView.Shape
    ) {
        // Read live metrics: the tab can outlive a rotation, so values captured
        // when it was created (e.g. portrait) would park it mid-screen in
        // landscape.
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()
        // The width is whatever the drag was using (a slim handle is dragged as
        // a widened square); the resting width is the handle's own — a pill for
        // the grabber, the full square while an eye glyph is up, which a drag
        // that started in the eye state must not shrink back to a pill.
        val centerX = params.x + params.width / 2
        val onRightEdge = centerX >= screenWidth / 2
        val y = params.y.coerceIn(0, (screenHeight - tabHeight).coerceAtLeast(0))
        val tabWidth = sideTabView?.restingWidth() ?: shape.widthFor(tabHeight)

        params.width = tabWidth
        params.x = edgeX(onRightEdge, screenWidth, tabWidth)
        params.y = y

        val maxY = (screenHeight - tabHeight).coerceAtLeast(1)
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

    private fun edgeX(onRightEdge: Boolean, screenWidth: Int, tabWidth: Int): Int {
        // Parked flush against the edge; the edge-facing side stays flat.
        return if (onRightEdge) screenWidth - tabWidth else 0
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
        sideTabDragging = false
        removeRemoveTarget()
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

    /** Refreshes the per-popup screen-size cache (one metrics call per open). */
    private fun refreshScreenSizeCache() {
        screenWidthCache = screenWidth()
        screenHeightCache = screenHeight()
    }

    /** Cached width while a popup is open; falls back to live metrics when unknown. */
    private fun cachedScreenWidth(): Int =
        screenWidthCache.takeIf { it > 0 } ?: screenWidth()

    /** Cached height while a popup is open; falls back to live metrics when unknown. */
    private fun cachedScreenHeight(): Int =
        screenHeightCache.takeIf { it > 0 } ?: screenHeight()

    private fun dpInt(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun popupStyle(): String =
        prefs().getString(KEY_POPUP_STYLE, POPUP_STYLE_FLOATING) ?: POPUP_STYLE_FLOATING

    /** Whether lowering the bottom sheet past the sentence row hides it. */
    private fun dragHideEnabled(): Boolean =
        prefs().getBoolean(KEY_POPUP_DRAG_HIDE, true)

    /**
     * Public entry point so in-app screens can show the same chip instead of a
     * system toast (see [AppToast.show], the app-wide entry point).
     */
    fun showToast(message: String) = toast(message)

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
                    // Assigned only after a successful attach: assigning
                    // before `addView` left a detached view in [toastView]
                    // when attach failed, and every later `toast()` then took
                    // the `existing.show()` branch on it — all overlay
                    // feedback silently dead until service restart.
                    windowManager.addView(created, toastParams)
                    toastView = created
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
        /**
         * Handle outline: [SideTabView.SHAPE_SQUARE] (viewfinder glyph) or
         * [SideTabView.SHAPE_SLIM] (a 1:3 pill carrying only a grabber). The
         * stored size is always the handle's height.
         */
        const val KEY_SIDE_TAB_SHAPE = "side_tab_shape"
        const val KEY_POPUP_STYLE = "popup_style"
        const val KEY_POPUP_SHOW_BAR = "popup_show_selection_bar"
        /**
         * When true, the popup's OCR field also shows the two-handle trim
         * slider: each notch chops a character off the start or the end of
         * the displayed sentence, for cutting out stray leading/trailing
         * artefacts the OCR picked up. Off by default — the field is compact
         * enough without it for passages that OCR cleanly.
         */
        const val KEY_POPUP_SHOW_TRIM = "popup_show_trim_slider"
        /**
         * With the trim feature on: whether a fresh popup opens with the
         * slider row visible. Alternative is hidden-until-toggled — the
         * sliders button left of the kana toggle shows it for that popup.
         */
        const val KEY_POPUP_TRIM_SHOWN_AT_START = "popup_trim_shown_at_start"
        /**
         * When true, capturing a screenshot for an Anki add closes the popup
         * outright instead of hiding it (and restoring it after the add).
         */
        const val KEY_POPUP_CLOSE_FOR_ANKI_SCREENSHOT = "popup_close_for_anki_screenshot"
        /** When false, lowering the sheet resizes but never enters the hidden state. */
        const val KEY_POPUP_DRAG_HIDE = "popup_drag_hide"
        /**
         * When true, a freshly opened popup starts in the hidden state (the
         * sentence row only, the dictionary WebView collapsed) instead of
         * expanding; tapping the grabber reveals it as usual.
         */
        const val KEY_POPUP_HIDDEN_AT_START = "popup_hidden_at_start"
        /** Remembered bottom-sheet height / floating size (fractions of the screen). */
        const val KEY_POPUP_SHEET_HEIGHT = "popup_sheet_height"
        const val KEY_POPUP_FLOAT_WIDTH = "popup_float_width"
        const val KEY_POPUP_FLOAT_HEIGHT = "popup_float_height"
        /** When true the floating window's bottom resize handle is disabled. */
        const val KEY_POPUP_FLOAT_LOCK = "popup_float_resize_locked"
        const val KEY_SELECTION_SHOW_CONFIRM = "selection_show_confirm"
        const val KEY_SELECTION_TAP_OUTSIDE_CLOSE = "selection_tap_outside_close"
        /**
         * When true, double-tapping the selection overlay (with a selection
         * drawn or not) takes a full-screen shot — for the plain OCR session
         * that frame is sent to the Camera OCR view, for an Anki screenshot
         * session it is the card's screenshot. Off restores the immediate
         * single-tap close with no double-tap detection.
         */
        const val KEY_SELECTION_DOUBLE_TAP_FULL = "selection_double_tap_full"
        const val KEY_DEBUG_INSPECTOR = "debug_window_inspector"
        /**
         * Debug-only: re-enables the side tab's long press (source preview).
         * Off by default — it opens a full-screen card, which is a diagnostic
         * rather than something a handle should do while you are trying to drag
         * it. Settings → Debug → Overlays.
         */
        const val KEY_DEBUG_SIDE_TAB_LONG_PRESS = "debug_side_tab_long_press"
        const val POPUP_STYLE_FLOATING = "floating"
        const val POPUP_STYLE_BOTTOM_SHEET = "bottom_sheet"

        /** Main line of the Settings → Popup dictionary preview passage. */
        private const val SAMPLE_PASSAGE = "漫画"

        /** The furigana beside it, covering the whole word. */
        private const val SAMPLE_READING = "まんが"

        // Popup sizing bounds.
        private const val SHEET_MAX_FRAC = 0.92f
        private const val SHEET_MIN_DP = 180
        private const val HEADER_MIN_DP = 56
        /** Dragging a sheet within this many dp of the sentence row = hidden. */
        private const val HIDE_SNAP_DP = 20
        /** A downward flick past this distance (dp) dismisses the sheet. */
        private const val SHEET_DISMISS_DIST_DP = 80
        /** And must exceed this downward velocity (px/s) to count as a flick. */
        private const val SHEET_DISMISS_VELOCITY = 1200f
        private const val FLOAT_MIN_WIDTH_DP = 220
        private const val FLOAT_MIN_HEIGHT_DP = 180
        private const val FLOAT_MAX_FRAC = 0.95f

        /** Reveal the drag-to-remove target once the tab enters the top 45%. */
        private const val REMOVE_TARGET_REVEAL_FRAC = 0.45f
        /** Drop radius as a multiple of the window radius (slight leniency). */
        private const val REMOVE_TARGET_HOT_FACTOR = 0.9f

        private const val DEBUG_FAB_DP = 56

        /**
         * Settle time after the debug inspector is torn down before a detection
         * gesture is dispatched.
         *
         * `removeView` returns before the window server has dropped the surface,
         * so a tap sent immediately still hits the departing sheet. Comfortably
         * above the few milliseconds the removal actually takes, and short
         * enough that a debug action still feels immediate.
         */
        private const val DEBUG_OVERLAY_SETTLE_MS = 150L
        private const val PERMISSION_TIMEOUT_MS = 20_000L
        private const val HIDE_SETTLE_MS = 150L
        private const val SELECTION_DEBOUNCE_MS = 220L
        /** Delay before re-checking the keyboard window after the field is focused. */
        private const val IME_SETTLE_MS = 150L
        private const val TAG = "SideTabAccessibilityService"

        // @Volatile: set on the service thread (bind/unbind), read from any
        // thread that resolves the live service (e.g. AppToast) — a plain
        // member can publish a half-torn reference on some JDK mappings and,
        // worse, an unbound one can stay cached forever.
        @Volatile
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
