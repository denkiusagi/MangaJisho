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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
            onCaptured = { bitmap -> viewModel.startReading(bitmap) },
            onClose = { viewModel.close() }
        )
        is OcrStage.Recognizing -> RecognizingStage(current.bitmap)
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

@Composable
private fun RecognizingStage(bitmap: Bitmap) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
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
 * Live back-camera view with a shutter. Takes ONE still and reports it; the
 * host leaves this stage. Torch toggle and tap-to-focus included — they cost
 * nothing on top of the binding and matter for photographing books.
 */
@Composable
private fun CameraCapture(
    onCaptured: (Bitmap) -> Unit,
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
    var torch by remember { mutableStateOf(false) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }

    // Leaving this stage (tab switch, photo taken, back) releases the camera —
    // binding is lifecycle-aware of the *activity*, so a tab switch alone
    // would otherwise keep it open.
    DisposableEffect(provider) {
        onDispose { provider?.unbindAll() }
    }

    val bound = provider != null
    LaunchedEffect(bound) {
        val pv = previewView ?: return@LaunchedEffect
        val p = provider ?: return@LaunchedEffect
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        p.unbindAll()
        try {
            camera = p.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageCapture
            )
        } catch (e: Exception) {
            Log.w(TAG, "Camera binding failed", e)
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
            modifier = Modifier.fillMaxSize()
        )
        LaunchedEffect(previewView, provider) { provider = context.cameraProvider() }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.4f), CircleShape)
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Back", tint = Color.White)
            }
            IconButton(
                onClick = {
                    torch = !torch
                    camera?.cameraControl?.enableTorch(torch)
                },
                modifier = Modifier.background(Color.Black.copy(alpha = 0.4f), CircleShape)
            ) {
                Icon(
                    if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                    contentDescription = "Torch",
                    tint = Color.White
                )
            }
        }

        // Shutter.
        IconButton(
            onClick = {
                try {
                    imageCapture.takePicture(
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val rotation = image.imageInfo.rotationDegrees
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
                                        bitmap = decodeCameraJpeg(bytes, rotation)
                                        withContext(Dispatchers.Main) {
                                            val decoded = bitmap
                                            if (decoded != null) {
                                                onCaptured(decoded)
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
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp)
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
    }
}

/** Decodes a camera JPEG with a hard long-side cap, then applies its rotation. */
private fun decodeCameraJpeg(bytes: ByteArray, degrees: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DECODE_SIDE)
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    return rotateAndCap(decoded, degrees)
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
