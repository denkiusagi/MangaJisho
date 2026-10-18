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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.mangajisho.MangaJishoApp
import app.mangajisho.ocr.OcrBlock
import app.mangajisho.ocr.OcrBox
import app.mangajisho.ocr.OcrResult
import app.mangajisho.ocr.models.ModelRepository
import app.mangajisho.ocr.models.ModelsMissingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OCR tab: read text from a **photo** (camera) or an image already on the
 * phone. The pipeline is the same one the screen-overlay flow uses — lines
 * detected, grouped into blocks (speech balloons), each block read as one
 * unit. Detected balloons are outlined on the image in reading order; tapping
 * one opens its text in the Dictionary tab, the app's full result host
 * (Yomitan rendering, Anki, audio, link navigation).
 */
@Composable
fun OcrScreen(
    modifier: Modifier = Modifier,
    /** Called when the user taps a detected block; [String] is its plain text. */
    onReadBlock: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<OcrStage>(OcrStage.Idle) }

    when (val current = stage) {
        is OcrStage.Idle -> IdleStage(
            modifier = modifier,
            onCamera = { stage = OcrStage.Camera },
            onImagePicked = { uri ->
                if (uri == null) {
                    stage = OcrStage.Idle
                } else {
                    scope.launch {
                        val bitmap = decodeGalleryBitmap(context, uri)
                        if (bitmap == null) {
                            toast(context, "Could not read that image")
                            stage = OcrStage.Idle
                        } else {
                            startReading(context, scope, bitmap) { stage = it }
                        }
                    }
                }
            }
        )
        is OcrStage.Camera -> CameraCapture(
            onCaptured = { bitmap -> startReading(context, scope, bitmap) { stage = it } },
            onClose = { stage = OcrStage.Idle }
        )
        is OcrStage.Recognizing -> RecognizingStage(current.bitmap)
        is OcrStage.Reading -> ReadingStage(
            state = current,
            onBack = {
                stage = OcrStage.Idle
            },
            onReadBlock = onReadBlock
        )
    }
}

/** Launches OCR on [bitmap], funnelling every outcome into [setStage]. */
private fun startReading(
    context: Context,
    scope: kotlinx.coroutines.CoroutineScope,
    bitmap: Bitmap,
    setStage: (OcrStage) -> Unit
) {
    // Main-scope coroutine: the engines internally shift the heavy work to
    // Dispatchers.Default, while stage writes and toasts must be main-thread.
    setStage(OcrStage.Recognizing(bitmap))
    scope.launch {
        val app = context.applicationContext as MangaJishoApp
        val next: OcrStage = try {
            when (val result = app.ocrEngineManager.recognizeText(bitmap)) {
                is OcrResult.Success -> OcrStage.Reading(bitmap, blocksForStage(result, bitmap))
                is OcrResult.DetectionEmpty -> {
                    toast(context, "No text detected in the image")
                    OcrStage.Idle
                }
                is OcrResult.EngineEmpty -> {
                    toast(context, "${result.engineName} found no text")
                    OcrStage.Idle
                }
            }
        } catch (e: ModelsMissingException) {
            toast(
                context,
                "Download the ${e.packTitle} model " +
                    "(${ModelRepository.formatBytes(e.sizeBytes)}) in Settings → OCR"
            )
            OcrStage.Idle
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "OCR failed", e)
            toast(context, "OCR failed: ${e.message ?: "unknown error"}")
            OcrStage.Idle
        }
        // Leaving with the bitmap unreferenced (back to entry): release its
        // pixels now rather than waiting for a finalizer. The Reading stage
        // keeps drawing it, so it survives.
        if (next == OcrStage.Idle) {
            bitmap.recycle()
        }
        setStage(next)
    }
}

/**
 * Blocks to show for a successful run. With no line geometry (detection off /
 * whole-image engine) the whole image becomes the one unit, so a tap anywhere
 * reads it — same content as the popup would have shown.
 */
private fun blocksForStage(result: OcrResult.Success, bitmap: Bitmap): List<OcrBlock> =
    result.blocks.ifEmpty {
        listOf(
            OcrBlock(
                box = OcrBox(0, 0, bitmap.width, bitmap.height),
                lines = emptyList(),
                text = result.text,
                furigana = result.furigana
            )
        )
    }

private fun toast(context: Context, message: String) {
    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
}

private sealed interface OcrStage {
    /** Entry: pick camera or gallery. */
    data object Idle : OcrStage

    /** Live camera view; the shutter takes the still. */
    data object Camera : OcrStage

    /** OCR running on [bitmap]. */
    data class Recognizing(val bitmap: Bitmap) : OcrStage

    /** Blocks detected and recognized; waiting for the user to pick one. */
    data class Reading(val bitmap: Bitmap, val blocks: List<OcrBlock>) : OcrStage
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
        Spacer(Modifier.height(8.dp))
        Text(
            "Point the camera at a page of manga, or pick an image from your " +
                "phone. Speech balloons are outlined and read as whole units — " +
                "tap one to look up its text.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun ReadingStage(
    state: OcrStage.Reading,
    onBack: () -> Unit,
    onReadBlock: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // Display transform (fit-center) of the bitmap in the canvas, computed
    // once per size and shared by the overlay and the tap hit-test.
    val transform: Pair<Offset, Float>? = remember(canvasSize, state.bitmap) {
        val bw = state.bitmap.width.toFloat()
        val bh = state.bitmap.height.toFloat()
        if (canvasSize.width <= 0 || canvasSize.height <= 0 || bw <= 0f || bh <= 0f) {
            null
        } else {
            val scale = min(canvasSize.width / bw, canvasSize.height / bh)
            val dx = (canvasSize.width - bw * scale) / 2f
            val dy = (canvasSize.height - bh * scale) / 2f
            Offset(dx, dy) to scale
        }
    }
    val textMeasurer = rememberTextMeasurer()

    Box(modifier = Modifier.fillMaxSize()) {
        Image(
            bitmap = state.bitmap.asImageBitmap(),
            contentDescription = "Photo to read",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
        )
        transform?.let { (offset, scale) ->
            // Block outlines + numbered badges, in reading order. The boxes
            // are the union of each balloon's lines (text bounds, not the
            // balloon outline).
            Canvas(modifier = Modifier.fillMaxSize()) {
                state.blocks.forEachIndexed { i, block ->
                    val rect = Rect(
                        offset.x + block.box.left * scale,
                        offset.y + block.box.top * scale,
                        offset.x + block.box.right * scale,
                        offset.y + block.box.bottom * scale
                    )
                    drawRoundRect(
                        color = scheme.primary,
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = CornerRadius(12f, 12f),
                        style = Stroke(width = 3.dp.toPx())
                    )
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
            // Tap-to-read: the first block containing the point opens in the
            // Dictionary tab.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.blocks, transform) {
                        detectTapGestures { tap ->
                            val bx = ((tap.x - offset.x) / scale).toInt()
                            val by = ((tap.y - offset.y) / scale).toInt()
                            val hit = state.blocks.firstOrNull { b ->
                                bx >= b.box.left && bx <= b.box.right &&
                                    by >= b.box.top && by <= b.box.bottom
                            }
                            if (hit != null) {
                                onReadBlock(hit.plainText.ifBlank { hit.text })
                            }
                        }
                    }
            )
        }
        // Top row: back to the entry stage, plus the hint.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.background(
                    scheme.surface.copy(alpha = 0.7f),
                    CircleShape
                )
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Back")
            }
            Spacer(Modifier.size(8.dp))
            Text(
                "Tap a balloon to read it",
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
                                val bitmap = image.toBitmapRotated()
                                image.close()
                                if (bitmap != null) {
                                    onCaptured(bitmap)
                                } else {
                                    toast(context, "Could not capture the photo")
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

/** JPEG payload of [image] as a software bitmap, rotated upright. */
private fun ImageProxy.toBitmapRotated(): Bitmap? = try {
    val buffer = planes[0].buffer
    val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
    buffer.rewind()
    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val degrees = imageInfo.rotationDegrees
    if (degrees != 0) {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        bitmap = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
        )
    }
    bitmap
} catch (e: Exception) {
    Log.w(TAG, "Failed to decode capture", e)
    null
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
private const val MAX_DECODE_SIDE = 2048

private const val TAG = "OcrScreen"

/**
 * Decodes a picked image upright (EXIF) and downscaled to [MAX_DECODE_SIDE],
 * always a software bitmap (the OCR path reads pixels; hardware bitmaps
 * cannot).
 */
private suspend fun decodeGalleryBitmap(context: Context, uri: Uri): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                var decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > MAX_DECODE_SIDE) {
                        val scale = MAX_DECODE_SIDE.toFloat() / maxSide
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                if (decoded.config == Bitmap.Config.HARDWARE) {
                    decoded = decoded.copy(Bitmap.Config.ARGB_8888, false)
                }
                decoded
            } else {
                // Pre-P: manual decode + EXIF rotation + sample-size downscale.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                } ?: return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= MAX_DECODE_SIDE &&
                    bounds.outHeight / (sample * 2) >= MAX_DECODE_SIDE
                ) {
                    sample *= 2
                }
                var bitmap = BitmapFactory.decodeStream(
                    context.contentResolver.openInputStream(uri),
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@runCatching null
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
                    bitmap = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height,
                        Matrix().apply { postRotate(degrees.toFloat()) }, true
                    )
                }
                bitmap
            }
        }.onFailure { Log.w(TAG, "Gallery decode failed", it) }.getOrNull()
    }
