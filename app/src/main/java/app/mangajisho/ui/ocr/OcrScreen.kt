package app.mangajisho.ui.ocr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.Rational
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.mangajisho.MangaJishoApp
import app.mangajisho.ocr.CameraOcrPrefs
import app.mangajisho.ocr.FuriganaSentence
import app.mangajisho.ocr.OcrBlock
import app.mangajisho.overlay.SideTabAccessibilityService
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import java.util.Locale

/**
 * OCR tab: read text from a **photo** (camera) or an image already on the
 * phone. The pipeline is the same one the screen-overlay flow uses — lines
 * detected, grouped into blocks (speech balloons), each block read as one
 * unit. Detected balloons are outlined on the image in reading order; tapping
 * one opens it in the user's chosen destination (Settings → Camera OCR):
 * the floating dictionary popup, or the Dictionary tab.
 *
 * The image and its blocks persist while the app is in memory — the user can
 * tap balloon after balloon; only the stage's X (or the process dying)
 * clears it. The image can be zoomed and panned; the outlines track it, and
 * with "Hide small boxes" on, boxes too small to read reappear as zoom makes
 * them bigger (a UI-level filter — the recognized data always has them).
 */
@Composable
fun OcrScreen(
    modifier: Modifier = Modifier,
    /** Dictionary-tab destination: tapped block's plain text is searched. */
    onReadBlock: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val viewModel: OcrScanViewModel = viewModel()
    val stage by viewModel.stage.collectAsState()
    val message by viewModel.message.collectAsState()

    LaunchedEffect(message) {
        message?.let {
            toast(context, it)
            viewModel.clearMessage()
        }
    }

    // OS back backs out of the flow, not out of the app: with an image in
    // any stage (camera preview, recognizing, reading) back closes it and
    // returns to the idle picker. Back on Idle falls through to the system
    // (the default finish).
    BackHandler(enabled = stage != OcrStage.Idle) { viewModel.close() }

    when (val current = stage) {
        is OcrStage.Idle -> IdleStage(
            modifier = modifier,
            onCamera = { viewModel.openCamera() },
            onImagePicked = { uri -> uri?.let(viewModel::startFromUri) }
        )
        is OcrStage.Camera -> CameraCapture(
            onCaptured = { bitmap, rotationDelta ->
                viewModel.startReading(bitmap, rotationDelta)
            },
            onClose = { viewModel.close() }
        )
        is OcrStage.Recognizing -> RecognizingStage(current.bitmap, current.rotationDelta)
        is OcrStage.Reading -> ReadingStage(
            state = current,
            viewModel = viewModel,
            onReadBlock = onReadBlock
        )
    }
}

private fun toast(context: Context, text: String) {
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun IdleStage(
    modifier: Modifier,
    onCamera: () -> Unit,
    onImagePicked: (Uri?) -> Unit
) {
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> onImagePicked(uri) }
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.PhotoCamera,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Read text from a photo",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onCamera, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.PhotoCamera, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Take a photo")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                galleryLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Choose an image")
        }
    }
}

/**
 * The captured still while OCR runs. When the photo was framed at an angle
 * (display rotation-locked, phone held sideways) it settles in from that
 * angle — rotating from what the preview showed into its final upright
 * orientation instead of snapping — with a quick fade for the common path.
 */
@Composable
private fun RecognizingStage(bitmap: Bitmap, rotationDelta: Int) {
    val rotation = remember(bitmap, rotationDelta) {
        Animatable(rotationDelta.toFloat())
    }
    val fadeIn = remember(bitmap) { Animatable(0.4f) }
    LaunchedEffect(bitmap, rotationDelta) {
        launch {
            rotation.animateTo(0f, tween(durationMillis = 500, easing = FastOutSlowInEasing))
        }
        fadeIn.animateTo(1f, tween(durationMillis = 220))
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationZ = rotation.value
                    alpha = fadeIn.value
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
        )
        CircularProgressIndicator()
    }
}

/**
 * The image with its block outlines. Pinch to zoom, drag to pan; the outlines
 * and badges track the image exactly (they are drawn through the same
 * transform the tap hit-test inverts).
 */
@Composable
private fun ReadingStage(
    state: OcrStage.Reading,
    viewModel: OcrScanViewModel,
    onReadBlock: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val prefs = remember {
        context.getSharedPreferences(CameraOcrPrefs.PREFS_NAME, Context.MODE_PRIVATE)
    }
    // Read on every entry: Settings is a different tab, so returning here
    // recomposes with the user's latest choices.
    var showBadges by remember { mutableStateOf(CameraOcrPrefs.showBadges(prefs)) }
    var hideSmall by remember { mutableStateOf(CameraOcrPrefs.hideSmallBoxes(prefs)) }
    var resultDestination by remember { mutableStateOf(CameraOcrPrefs.resultDestination(prefs)) }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var stageOrigin by remember { mutableStateOf(Offset.Zero) }
    var scale by remember(state.bitmap) { mutableStateOf(1f) }
    var offset by remember(state.bitmap) { mutableStateOf(Offset.Zero) }
    val textMeasurer = rememberTextMeasurer()

    // Fit-center base of the bitmap in the canvas + the zoom multiplyer.
    val fit: Float? = remember(canvasSize, state.bitmap) {
        val bw = state.bitmap.width.toFloat()
        val bh = state.bitmap.height.toFloat()
        if (canvasSize.width <= 0 || canvasSize.height <= 0 || bw <= 0f || bh <= 0f) {
            null
        } else {
            min(canvasSize.width / bw, canvasSize.height / bh)
        }
    }
    val canvasCenter = Offset(
        canvasSize.width / 2f,
        canvasSize.height / 2f
    )
    val bitmapCenter = Offset(
        state.bitmap.width / 2f,
        state.bitmap.height / 2f
    )

    // image point -> canvas point. At scale 1 / zero offset this is exactly
    // fit-center, so the plain drawing path is the special case of the
    // zoomed one (and the outlines can never drift from the image).
    fun toCanvas(p: Offset): Offset =
        canvasCenter + (p - bitmapCenter) * (fit ?: 1f) * scale + offset

    // canvas point -> image point (the tap hit-test).
    fun toImage(p: Offset): Offset = (p - offset - canvasCenter) / ((fit ?: 1f) * scale) + bitmapCenter

    // Keep the image on screen: pan is bounded to the overhang the current
    // zoom creates, so the bitmap can never be flung out of view.
    fun clampOffset() {
        val fitScale = fit ?: return
        val shownW = state.bitmap.width * fitScale * scale
        val shownH = state.bitmap.height * fitScale * scale
        val limitX = max(0f, (shownW - canvasSize.width) / 2f)
        val limitY = max(0f, (shownH - canvasSize.height) / 2f)
        offset = Offset(
            offset.x.coerceIn(-limitX, limitX),
            offset.y.coerceIn(-limitY, limitY)
        )
    }

    // Boxes too small to read (small text, false positives) drop out at this
    // zoom level and reappear when zooming makes them bigger. UI-level only:
    // the recognized data is untouched.
    val minBoxPx = with(androidx.compose.ui.platform.LocalDensity.current) { MIN_BOX_DP.dp.toPx() }
    fun isVisible(block: OcrBlock): Boolean {
        if (!hideSmall) return true
        val total = (fit ?: 1f) * scale
        val w = (block.box.right - block.box.left) * total
        val h = (block.box.bottom - block.box.top) * total
        return min(w, h) >= minBoxPx
    }

    // Zoom around the pinch centroid, then pan; the image point under the
    // fingers stays under them while the scale changes:
    //   toCanvas(p) = canvasCenter + (p - bitmapCenter) * fit * scale + offset
    //   ⇒ offset = centroid - canvasCenter - (imagePoint - bitmapCenter) * fit * scale
    fun applyTransform(centroid: Offset, pan: Offset, zoom: Float) {
        val fitScale = fit ?: return
        val imagePoint = toImage(centroid)
        scale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        offset = centroid - canvasCenter -
            (imagePoint - bitmapCenter) * (fitScale * scale) + pan
        clampOffset()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { stageOrigin = it.positionInRoot() }
            // Pinch zoom + drag pan. Taps are a separate pointerInput below:
            // each block sees the stream independently, and a tap has no
            // transform while a drag has no tap.
            .pointerInput(fit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    applyTransform(centroid, pan, zoom)
                }
            }
    ) {
        Image(
            bitmap = state.bitmap.asImageBitmap(),
            contentDescription = "Photo to read",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                // The image rides the SAME transform the overlays use:
                // toCanvas(p) = canvasCenter + (p - bitmapCenter) * fit * scale
                // + offset decomposes into scale-around-canvas-center
                // (transformOrigin 0.5 of a full-size layer) followed by
                // translation, so a graphicsLayer with these three values
                // puts every bitmap pixel exactly where toCanvas says.
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
        )
        if (fit != null) {
            // Block outlines + numbered badges, in reading order. The boxes
            // are the union of each balloon's lines (text bounds, not the
            // balloon outline).
            Canvas(modifier = Modifier.fillMaxSize()) {
                state.blocks.forEachIndexed { i, block ->
                    if (!isVisible(block)) return@forEachIndexed
                    val rect = Rect(
                        toCanvas(Offset(block.box.left.toFloat(), block.box.top.toFloat())),
                        toCanvas(Offset(block.box.right.toFloat(), block.box.bottom.toFloat()))
                    )
                    drawRoundRect(
                        color = scheme.primary,
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = CornerRadius(12f, 12f),
                        style = Stroke(width = 3.dp.toPx())
                    )
                    if (!showBadges) return@forEachIndexed
                    val badgeRadius = 10.dp.toPx()
                    val center = Offset(
                        (rect.right - badgeRadius).coerceAtLeast(rect.left + badgeRadius),
                        rect.top + badgeRadius
                    )
                    drawCircle(color = scheme.primary, center = center, radius = badgeRadius)
                    // Number the badge: measured once, centred in the circle.
                    val label = textMeasurer.measure(
                        "${i + 1}",
                        TextStyle(color = scheme.onPrimary, fontSize = 11.sp)
                    )
                    drawText(
                        label,
                        topLeft = Offset(
                            center.x - label.size.width / 2f,
                            center.y - label.size.height / 2f
                        )
                    )
                }
            }
        }
        // Tap-to-read: the first visible block containing the point opens in
        // the user's chosen destination. A separate pointerInput from the
        // transform one: both see the stream, and a tap has no transform.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state.blocks) {
                    detectTapGestures { tap ->
                        if (fit == null) return@detectTapGestures
                        val imagePoint = toImage(tap)
                        val hit = state.blocks.firstOrNull { block ->
                            isVisible(block) &&
                                imagePoint.x >= block.box.left &&
                                imagePoint.x <= block.box.right &&
                                imagePoint.y >= block.box.top &&
                                imagePoint.y <= block.box.bottom
                        } ?: return@detectTapGestures
                        val text = hit.plainText.ifBlank { hit.text }
                        if (resultDestination == CameraOcrPrefs.DEST_POPUP) {
                            // Anchor the popup at the block's on-screen box
                            // (canvas -> root -> screen), so it lands next to
                            // the balloon tapped.
                            val displayRect = Rect(
                                toCanvas(Offset(hit.box.left.toFloat(), hit.box.top.toFloat())),
                                toCanvas(Offset(hit.box.right.toFloat(), hit.box.bottom.toFloat()))
                            ).translate(stageOrigin)
                            val rootLoc = IntArray(2).also { view.getLocationOnScreen(it) }
                            val displayOnScreen = Rect(
                                displayRect.left + rootLoc[0],
                                displayRect.top + rootLoc[1],
                                displayRect.right + rootLoc[0],
                                displayRect.bottom + rootLoc[1]
                            )
                            val service = SideTabAccessibilityService.instance
                            if (service != null) {
                                // The popup anchors at an android.graphics.Rect
                                // in screen coordinates.
                                val anchor = android.graphics.Rect(
                                    displayRect.left.roundToInt(),
                                    displayRect.top.roundToInt(),
                                    displayRect.right.roundToInt(),
                                    displayRect.bottom.roundToInt()
                                )
                                service.showPopupLookupFromApp(
                                    hit.furigana ?: FuriganaSentence.plain(text),
                                    anchor
                                )
                                return@detectTapGestures
                            }
                            // No accessibility service: the popup lives in
                            // it. The Dictionary tab is the destination that
                            // always works — but say so, a silent fallback
                            // reads as the tap doing nothing.
                            toast(context, "Popup requires accessibility permission")
                        }
                        onReadBlock(text)
                    }
                }
        )
        // Top row: close the stage, plus the hint.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { viewModel.close() },
                modifier = Modifier.background(
                    scheme.surface.copy(alpha = 0.7f),
                    CircleShape
                )
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
            Spacer(Modifier.size(8.dp))
            Text(
                "Tap a balloon to read it — pinch to zoom",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                modifier = Modifier.background(
                    scheme.surface.copy(alpha = 0.7f),
                    RoundedCornerShape(16.dp)
                ).padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Camera
// ---------------------------------------------------------------------------

/**
 * Live camera view with a shutter. Takes ONE still and reports it; the host
 * leaves this stage. Torch toggle and tap-to-focus included — they cost
 * nothing on top of the binding and matter for photographing books. The
 * front camera and the facing's other lenses (ultrawide/tele, when the
 * device exposes them) switch from the controls around the shutter.
 *
 * Three capture-fidelity rules live here:
 * 1. **WYSIWYG** — the still is exactly the framed shot. Both use cases are
 *    bound in a [UseCaseGroup] with a [ViewPort] matching the preview view,
 *    so Preview and ImageCapture cover the same sensor region, and the
 *    delivered `ImageProxy.cropRect` (in-memory captures are NOT cropped by
 *    CameraX) is applied by [decodeCameraJpeg].
 * 2. **Orientation follows the physical device**, not the display rotation:
 *    an [OrientationEventListener] drives `ImageCapture.targetRotation`, so a
 *    photo taken with the phone held sideways comes out landscape-upright
 *    even when the activity itself is rotation-locked — and upright-portrait
 *    again when the phone is turned back. See [CameraOrientation].
 * 3. **The controls rotate with the physical grip** (animated) when the
 *    display is rotation-locked — both the signal that a sideways shot will
 *    come out landscape and the readable orientation for whoever is holding
 *    the phone that way. The captured still settles into its final upright
 *    orientation with the same angle, animated in the recognizing stage.
 */
@Composable
private fun CameraCapture(
    onCaptured: (Bitmap, Int) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val captureScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (!hasPermission) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Camera permission is needed to photograph a page.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Grant camera access")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onClose) { Text("Back") }
        }
        return
    }

    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var previewSize by remember { mutableStateOf<IntSize?>(null) }
    var torch by remember { mutableStateOf(false) }
    var lensFacing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    // null = bind the facing's default camera (the one CameraX itself
    // picks); non-null = a specific lens chosen from the chips row.
    var selectedCamera by remember { mutableStateOf<CameraInfo?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }

    // Physical device orientation -> capture target rotation. The display
    // rotation is the fallback (it equals the physical orientation whenever
    // the activity is free to rotate), but the accelerometer is the source
    // of truth when rotation is locked: the phone can be held sideways while
    // this view stays portrait, and the still must still come out upright
    // *as held*. CameraX's documented pairing (UseCase.snapToSurfaceRotation)
    // converts the snapped angle into the Surface rotation whose baked
    // rotationDegrees makes the JPEG upright in that physical orientation.
    // Only ImageCapture's target rotation is driven — never Preview's, whose
    // surface is this still-portrait view.
    val rootView = LocalView.current
    // The display's rotation for THIS composition: with auto-rotate on any
    // rotation recreates the activity, so remembering it once per
    // composition is exactly its lifetime; with rotation locked it never
    // changes. It drives the ViewPort's rotation parameter and the UI
    // rotation delta below.
    val displayRotation = remember { rootView.display?.rotation ?: Surface.ROTATION_0 }
    val targetRotation = remember {
        MutableStateFlow(displayRotation)
    }
    val orientationListener = remember {
        object : OrientationEventListener(context) {
            private var snappedAngle = CameraOrientation.UNKNOWN

            override fun onOrientationChanged(orientation: Int) {
                val snapped = CameraOrientation.snapAngle(orientation, snappedAngle)
                if (snapped == CameraOrientation.UNKNOWN) return
                snappedAngle = snapped
                val rotation = CameraOrientation.surfaceRotation(snapped)
                if (rotation != targetRotation.value) targetRotation.value = rotation
            }
        }
    }
    LaunchedEffect(Unit) {
        targetRotation.collect { imageCapture.targetRotation = it }
    }
    DisposableEffect(Unit) {
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        onDispose { orientationListener.disable() }
    }

    // The lenses the current facing offers, widest first. getLensFacing()
    // can throw on devices that cannot report a facing — filter defensively,
    // a camera that can't say which way it points is not selectable anyway.
    // Then the FOV filter: OEMs expose hidden/duplicate sensors as extra
    // camera ids — a Samsung A54 lists a second "front" camera that is the
    // SAME 3.72mm lens on a smaller sensor (≈0.9× by the AOV math), and no
    // system camera app offers it as a choice. A lens row is a FOV choice:
    // keep the default (ratio ≈ 1.0) and anything meaningfully wider or
    // longer; near-1.0 duplicates are not choices.
    val lensCameras = remember(provider, lensFacing) {
        fun ratioOf(info: CameraInfo): Float =
            runCatching { info.intrinsicZoomRatio }.getOrDefault(1f)

        provider?.availableCameraInfos.orEmpty()
            .filter { info -> runCatching { info.lensFacing == lensFacing }.getOrDefault(false) }
            .filter { info -> isSelectableLensRatio(ratioOf(info)) }
            // Merge same-label survivors onto the one closest to the true
            // default, so a "1×" chip is the facing's actual default rather
            // than a near-clone that happened to sort first.
            .groupBy { info -> zoomLabel(ratioOf(info)) }
            .mapNotNull { group -> group.value.minByOrNull { info -> abs(ratioOf(info) - 1f) } }
            .sortedBy { info -> ratioOf(info) }
    }
    // The facing's default camera has intrinsic zoom ratio 1.0 (guaranteed
    // by CameraInfo.getIntrinsicZoomRatio) — "closest to 1" survives devices
    // that report 0.98 or 1.05.
    val defaultCamera = remember(lensCameras) {
        lensCameras.minByOrNull { info ->
            abs(runCatching { info.intrinsicZoomRatio }.getOrDefault(1f) - 1f)
        }
    }
    val hasFrontCamera = remember(provider) {
        provider?.let {
            runCatching { it.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        } == true
    }

    // Controls rotation: with the display locked, tilting the phone rotates
    // the whole control cluster to the physical grip (animated — the snap
    // read as the UI glitching). graphicsLayer also rotates hit-testing, so
    // the buttons stay tappable right where they are drawn.
    val targetRotationState by targetRotation.collectAsState()
    val controlsRotation = CameraOrientation.rotationDeltaDegrees(
        targetRotationState,
        displayRotation
    )
    val controlsAngle by animateFloatAsState(
        targetValue = controlsRotation.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "cameraControlsRotation"
    )
    // Torch visibility follows the BOUND camera — ultrawide/front cameras
    // without a flash unit would leave a dead button otherwise.
    val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true

    // Leaving this stage (tab switch, photo taken, back) releases the camera —
    // binding is lifecycle-aware of the *activity*, so a tab switch alone
    // would otherwise keep it open.
    DisposableEffect(provider) {
        onDispose { provider?.unbindAll() }
    }

    // The camera to bind: the chosen lens's own selector, else the facing
    // default. Changing either (flip / lens chip) rebinds; the UseCaseGroup
    // is rebuilt because a rebind detaches the previous use cases.
    val bindSelector = remember(lensFacing, selectedCamera) {
        selectedCamera?.cameraSelector
            ?: CameraSelector.Builder().requireLensFacing(lensFacing).build()
    }
    val bound = provider != null && previewSize != null
    LaunchedEffect(bound, bindSelector) {
        if (!bound) return@LaunchedEffect
        val pv = previewView ?: return@LaunchedEffect
        val p = provider ?: return@LaunchedEffect
        val size = previewSize ?: return@LaunchedEffect
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        // WYSIWYG: both use cases crop to a ViewPort matching the preview
        // view's field of view. Without it the preview (FILL_CENTER, full
        // screen) shows a tall crop of the sensor while ImageCapture grabs
        // the whole 4:3 buffer — the photo comes back with a wider view
        // than the viewfinder ever showed. With it, CameraX computes the
        // SAME sensor region for both, so the capture is exactly the framed
        // shot. In-memory takePicture does NOT physically crop: the region
        // arrives as ImageProxy.cropRect and the decoder applies it.
        val viewport = ViewPort.Builder(
            Rational(size.width, size.height),
            displayRotation
        ).build()
        val useCaseGroup = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(imageCapture)
            .setViewPort(viewport)
            .build()
        p.unbindAll()
        try {
            val boundCamera = p.bindToLifecycle(lifecycleOwner, bindSelector, useCaseGroup)
            camera = boundCamera
            // The torch does not survive an unbind. Re-light it if the new
            // camera has a flash; drop the state otherwise so the button
            // doesn't pretend.
            if (boundCamera.cameraInfo.hasFlashUnit()) {
                if (torch) boundCamera.cameraControl.enableTorch(true)
            } else {
                torch = false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Camera binding failed", e)
            // A chosen lens that cannot serve both use cases (some devices
            // list depth/macro ids among the available cameras) falls back
            // to the facing's default — clearing the selection restarts
            // this effect with the default selector.
            if (selectedCamera != null) selectedCamera = null
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx ->
                PreviewView(ctx).also { pv ->
                    // Tap-to-focus: a metering action at the tap point.
                    pv.setOnTouchListener { v, event ->
                        val cam = camera ?: return@setOnTouchListener false
                        if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                            val point = pv.meteringPointFactory
                                .createPoint(event.x, event.y)
                            cam.cameraControl.startFocusAndMetering(
                                FocusMeteringAction.Builder(point).build()
                            )
                        }
                        false
                    }
                    previewView = pv
                }
            },
            modifier = Modifier
                .fillMaxSize()
                // Feeds the ViewPort's aspect ratio: zero sizes (not yet
                // laid out) are ignored so `bound` only flips on a real
                // measurement.
                .onSizeChanged { if (it.width > 0 && it.height > 0) previewSize = it }
        )
        LaunchedEffect(previewView, provider) { provider = context.cameraProvider() }

        // Each control spins IN PLACE with the physical grip (see
        // controlsRotation above) — the icons stay upright to whoever holds
        // the phone sideways, which is also the indication that the photo
        // will come out landscape. The layer is NOT applied to a wrapper
        // around the whole cluster: a full-screen layer rotated 90° keeps
        // only a screen-width band visible and would fling the edge-docked
        // Back/Torch row offscreen. The preview itself never rotates — its
        // stream belongs to the display frame.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .gripRotation(controlsAngle)
                    .background(Color.Black.copy(alpha = 0.4f), CircleShape)
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Back", tint = Color.White)
            }
            if (hasFlash) {
                IconButton(
                    onClick = {
                        torch = !torch
                        camera?.cameraControl?.enableTorch(torch)
                    },
                    modifier = Modifier
                        .gripRotation(controlsAngle)
                        .background(Color.Black.copy(alpha = 0.4f), CircleShape)
                ) {
                    Icon(
                        if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        contentDescription = "Torch",
                        tint = Color.White
                    )
                }
            } else {
                Spacer(Modifier.size(48.dp))
            }
        }

        // Lens chips: the facing's lenses as ×labels, widest first. Only
        // shown when there IS a choice; single-lens facings stay quiet.
        if (lensCameras.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 116.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                lensCameras.forEach { info ->
                    val selected = (selectedCamera ?: defaultCamera) === info
                    LensChip(
                        label = zoomLabel(
                            runCatching { info.intrinsicZoomRatio }.getOrDefault(1f)
                        ),
                        selected = selected,
                        gripAngle = controlsAngle,
                        onClick = { selectedCamera = info }
                    )
                }
            }
        }

        // Bottom cluster: an empty slot left of the shutter keeps it dead
        // center; the flip takes the right slot.
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.size(80.dp))
            IconButton(
                    onClick = {
                        try {
                            imageCapture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val rotation = image.imageInfo.rotationDegrees
                                        // The ViewPort region, in the delivered
                                        // buffer's space (already adjusted if the
                                        // HAL rotated the JPEG itself). Copy before
                                        // close; the decoder crops to this so the
                                        // photo is exactly what the viewfinder
                                        // showed.
                                        val crop = image.cropRect?.let { android.graphics.Rect(it) }
                                        // The framing angle: how the preview content
                                        // appeared rotated on this display at the
                                        // moment of capture. The recognizing stage
                                        // settles the still from this angle into its
                                        // final upright orientation.
                                        val settleDelta = CameraOrientation.rotationDeltaDegrees(
                                            targetRotation.value,
                                            displayRotation
                                        )
                                        val bytes = try {
                                            val buffer = image.planes.firstOrNull()?.buffer
                                                ?: throw IllegalStateException("Camera image had no JPEG plane")
                                            ByteArray(buffer.remaining()).also(buffer::get)
                                        } catch (e: Exception) {
                                            Log.w(TAG, "Failed to read captured JPEG", e)
                                            null
                                        } finally {
                                            image.close()
                                        }
                                        if (bytes == null) {
                                            toast(context, "Could not capture the photo")
                                            return
                                        }
                                        // JPEG decode/rotation can allocate tens of MB.
                                        // Keep it off the UI thread and let composition
                                        // cancellation discard a late camera result.
                                        captureScope.launch(Dispatchers.IO) {
                                            var bitmap: Bitmap? = null
                                            try {
                                                bitmap = decodeCameraJpeg(bytes, rotation, crop)
                                                withContext(Dispatchers.Main) {
                                                    val decoded = bitmap
                                                    if (decoded != null) {
                                                        onCaptured(decoded, settleDelta)
                                                        bitmap = null // ownership moved to the ViewModel
                                                    } else {
                                                        toast(context, "Could not capture the photo")
                                                    }
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Log.w(TAG, "Failed to decode captured JPEG", e)
                                                withContext(Dispatchers.Main) {
                                                    toast(context, "Could not capture the photo")
                                                }
                                            } finally {
                                                bitmap?.recycle()
                                            }
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        Log.w(TAG, "Capture failed", exception)
                                        toast(context, "Capture failed: ${exception.message}")
                                    }
                                }
                            )
                        } catch (e: Exception) {
                            Log.w(TAG, "Capture failed", e)
                        }
                    },
                    modifier = Modifier
                        .gripRotation(controlsAngle)
                        .size(72.dp)
                        .background(Color.White.copy(alpha = 0.9f), CircleShape)
                        .padding(4.dp)
                        .background(Color.White, CircleShape)
                ) {
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription = "Take photo",
                        tint = Color.Black,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Box(
                    modifier = Modifier.size(80.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasFrontCamera) {
                        IconButton(
                            onClick = {
                                // Flip: back to the new facing's default lens.
                                selectedCamera = null
                                lensFacing =
                                    if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                        CameraSelector.LENS_FACING_FRONT
                                    } else {
                                        CameraSelector.LENS_FACING_BACK
                                    }
                            },
                            modifier = Modifier
                                .gripRotation(controlsAngle)
                                .background(Color.Black.copy(alpha = 0.4f), CircleShape)
                        ) {
                            Icon(
                                Icons.Filled.Cameraswitch,
                                contentDescription = "Switch camera",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }
}

/**
 * One selectable lens in the chips row: a small circle with the lens's
 * intrinsic zoom ratio ("1×", "0.6×"). The selected lens renders inverted,
 * matching the shutter's white-on-black language.
 */
@Composable
private fun LensChip(
    label: String,
    selected: Boolean,
    gripAngle: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .gripRotation(gripAngle)
            .background(
                if (selected) Color.White else Color.Black.copy(alpha = 0.4f),
                CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Color.White,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/**
 * Spins a camera control in place (around its own center) so it reads
 * upright in the physical grip while the display stays rotation-locked.
 * Hit-testing follows the layer, so the control stays tappable exactly
 * where it is drawn.
 */
private fun Modifier.gripRotation(angle: Float): Modifier = graphicsLayer {
    rotationZ = angle
}

/** "1×", "0.6×", "2.5×" — whole ratios drop the decimal, others keep one. */
private fun zoomLabel(ratio: Float): String {
    val rounded = round(ratio * 10) / 10f
    val whole = rounded.toInt()
    return if (whole.toFloat() == rounded) "$whole×"
    else String.format(Locale.US, "%.1f×", rounded)
}

/**
 * Lenses whose intrinsic zoom ratio represents a real FOV choice worth a
 * chip. OEMs expose hidden/duplicate sensors as extra camera ids: a Samsung
 * A54 lists a second "front" camera that is the same lens on a smaller
 * sensor, which the AOV math reports as ≈0.9×, and no system camera app
 * offers it. Rule: the default camera (ratio ≈ 1.0, within
 * [DEFAULT_LENS_RATIO_EPSILON]) plus anything meaningfully wider (≤
 * [SELECTABLE_LENS_MIN_RATIO]) or longer (≥ [SELECTABLE_LENS_MAX_RATIO]);
 * ratios in between are duplicates of the default's FOV, not choices.
 */
internal fun isSelectableLensRatio(ratio: Float): Boolean =
    ratio <= SELECTABLE_LENS_MIN_RATIO ||
        ratio >= SELECTABLE_LENS_MAX_RATIO ||
        abs(ratio - 1f) < DEFAULT_LENS_RATIO_EPSILON

/** Meaningfully wider than the default lens: selectable as an ultrawide. */
internal const val SELECTABLE_LENS_MIN_RATIO = 0.85f

/** Meaningfully longer than the default lens: selectable as a tele. */
internal const val SELECTABLE_LENS_MAX_RATIO = 1.15f

/** Close enough to 1.0 to be the facing's default camera. */
internal const val DEFAULT_LENS_RATIO_EPSILON = 0.05f

/**
 * Decodes a camera JPEG, crops it to the ViewPort region (what the
 * viewfinder showed), rotates it upright and caps the long side.
 *
 * The crop rect is expressed in the DELIVERED buffer's space and
 * [rotationDegrees] rotates that same buffer, so the crop must be applied
 * BEFORE the rotation — the rect's coordinates would otherwise no longer
 * line up with the pixels.
 */
private fun decodeCameraJpeg(
    bytes: ByteArray,
    rotationDegrees: Int,
    crop: android.graphics.Rect?
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DECODE_SIDE)
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    // The crop rect is in full-resolution coordinates; scale it into the
    // sampled bitmap's space and clamp to its bounds.
    val sample = options.inSampleSize
    val rect = crop?.takeIf { it.width() > 0 && it.height() > 0 }?.let {
        android.graphics.Rect(
            (it.left / sample).coerceIn(0, decoded.width),
            (it.top / sample).coerceIn(0, decoded.height),
            (it.right / sample).coerceIn(0, decoded.width),
            (it.bottom / sample).coerceIn(0, decoded.height)
        )
    }
    val cropped = if (
        rect != null && rect.width() > 0 && rect.height() > 0 &&
        (rect.width() < decoded.width || rect.height() < decoded.height)
    ) {
        val part = Bitmap.createBitmap(decoded, rect.left, rect.top, rect.width(), rect.height())
        if (part !== decoded) decoded.recycle()
        part
    } else {
        decoded
    }
    val result = rotateAndCap(cropped, rotationDegrees)
    // Capture diagnostics: the ViewPort crop (full-buffer space) and the
    // final orientation are what the WYSIWYG and physical-rotation rules
    // actually produce — the one line that tells both at a glance.
    Log.i(
        TAG,
        "Capture decoded ${result.width}x${result.height} " +
            "rotation=$rotationDegrees crop=${rect ?: "full"}"
    )
    return result
}

/** Rotates [bitmap] upright and ensures its longest side is at most [MAX_DECODE_SIDE]. */
private fun rotateAndCap(bitmap: Bitmap, degrees: Int): Bitmap {
    var current = bitmap
    try {
        if (degrees != 0) {
            val rotated = Bitmap.createBitmap(
                current, 0, 0, current.width, current.height,
                Matrix().apply { postRotate(degrees.toFloat()) }, true
            )
            if (rotated !== current) current.recycle()
            current = rotated
        }
        val target = fitDecodeDimensions(current.width, current.height, MAX_DECODE_SIDE)
        if (target.width == current.width && target.height == current.height) return current
        val scaled = Bitmap.createScaledBitmap(current, target.width, target.height, true)
        if (scaled !== current) current.recycle()
        return scaled
    } catch (e: Exception) {
        current.recycle()
        throw e
    }
}

/** The camera provider, awaited from a composable. */
private suspend fun Context.cameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.cancel(e)
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

// ---------------------------------------------------------------------------
// Gallery decoding
// ---------------------------------------------------------------------------

/** Max decoded side: enough for the detector (960) and sharp line crops. */
internal const val MAX_DECODE_SIDE = 2048

private const val TAG = "OcrScreen"

/** Pinch-zoom bounds of the reading stage (1 = fit in view). */
private const val MIN_SCALE = 1f
private const val MAX_SCALE = 8f

/**
 * Blocks whose smaller on-screen side is under this are hidden when "Hide
 * small boxes" is on — until zooming pushes them over the line.
 */
private const val MIN_BOX_DP = 20f

/**
 * Decodes a picked image upright (EXIF) and downscaled to [MAX_DECODE_SIDE],
 * always a software bitmap (the OCR path reads pixels; hardware bitmaps
 * cannot). Internal so [OcrScanViewModel.startFromUri] can run it in its own
 * scope.
 */
internal suspend fun decodeGalleryBitmap(context: Context, uri: Uri): Bitmap? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                var decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > MAX_DECODE_SIDE) {
                        val target = fitDecodeDimensions(
                            info.size.width, info.size.height, MAX_DECODE_SIDE
                        )
                        decoder.setTargetSize(
                            target.width,
                            target.height
                        )
                    }
                }
                if (decoded.config == Bitmap.Config.HARDWARE) {
                    val software = decoded.copy(Bitmap.Config.ARGB_8888, false)
                        ?: return@runCatching null
                    decoded.recycle()
                    decoded = software
                }
                rotateAndCap(decoded, 0)
            } else {
                // Pre-P: manual decode + EXIF rotation + sample-size downscale.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                } ?: return@runCatching null
                val sample = calculateInSampleSize(
                    bounds.outWidth, bounds.outHeight, MAX_DECODE_SIDE
                )
                var bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(
                        stream,
                        null,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                } ?: return@runCatching null
                val degrees = when (
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        android.media.ExifInterface(stream)
                            .getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL
                            )
                    } ?: android.media.ExifInterface.ORIENTATION_NORMAL
                ) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
                if (degrees != 0) {
                    val rotated = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height,
                        Matrix().apply { postRotate(degrees.toFloat()) }, true
                    )
                    if (rotated !== bitmap) bitmap.recycle()
                    bitmap = rotated
                }
                rotateAndCap(bitmap, 0)
            }
        }.onFailure { Log.w(TAG, "Gallery decode failed", it) }.getOrNull()
    }
