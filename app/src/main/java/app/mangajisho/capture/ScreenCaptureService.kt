package app.mangajisho.capture

import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Foreground service that owns the [MediaProjection] session and mirrors the
 * default display into an [ImageReader]. Screenshots are never saved to disk;
 * [captureFrame] returns the current screen as a [Bitmap] on demand.
 *
 * Android 14+ requires a running foreground service of type `mediaProjection`
 * before [MediaProjection.createVirtualDisplay], and the projection consent is
 * single-use per activation — so the session is kept alive across lookups until
 * the user disables the side tab or the service is stopped.
 *
 * Frames are timestamp-gated: call [markFrameBoundary] right after hiding any
 * overlay windows; [captureFrame] then skips frames captured before that point
 * so our own UI never ends up in the OCR input.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var ready = false

    @Volatile
    private var acceptAfterNs = 0L

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startProjection(intent)
            ACTION_STOP -> stopProjection()
        }
        return START_NOT_STICKY
    }

    private fun startProjection(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != RESULT_OK || resultData == null) {
            Log.w(TAG, "Screen capture permission not granted")
            stopSelf()
            return
        }

        startAsForeground()

        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        val projection = projectionManager.getMediaProjection(resultCode, resultData) ?: run {
            Log.w(TAG, "getMediaProjection returned null")
            stopSelf()
            return
        }
        mediaProjection = projection

        // Must register the callback before creating the virtual display.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                super.onStop()
                releaseProjection()
            }
        }, mainHandler)

        val size = screenSize()
        val density = resources.displayMetrics.densityDpi
        val reader = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = try {
            projection.createVirtualDisplay(
                "MangaJishoCapture",
                size.x,
                size.y,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
        } catch (e: Throwable) {
            Log.e(TAG, "createVirtualDisplay failed", e)
            stopProjection()
            return
        }

        ready = true
        Log.i(TAG, "Screen capture ready: ${size.x}x${size.y} @ $density dpi")
    }

    private fun startAsForeground() {
        val channelId = "screen_capture"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Screen capture",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification: Notification = Notification.Builder(this, channelId)
            .setContentTitle("MangaJisho")
            .setContentText("Screen capture active")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        resizeVirtualDisplay()
    }

    /** Re-sizes the virtual display + ImageReader when the screen rotates. */
    private fun resizeVirtualDisplay() {
        val display = virtualDisplay ?: return
        val projection = mediaProjection ?: return
        if (!ready) return

        val size = screenSize()
        val currentReader = imageReader
        // Same size = a non-rotation config change; don't churn the surface.
        if (currentReader != null && currentReader.width == size.x && currentReader.height == size.y) return
        val density = resources.displayMetrics.densityDpi
        val newReader = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 2)

        try {
            // Resize while the old surface is still attached, THEN publish the
            // new one: if this half throws, the old reader remains valid and
            // bound, so nothing is broken — reversed, a thrown resize would
            // leave the display pointing at a surface we were about to close,
            // and every later capture would time out.
            display.resize(size.x, size.y, density)
            display.surface = newReader.surface
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to resize virtual display", e)
            newReader.close()
            return
        }

        // Publish the new reader BEFORE closing the old one: captureScreenFrame
        // grabs whatever `imageReader` holds, so closing first could hand it a
        // closed reader mid-acquire. A frame composed at the pre-rotation size
        // may still be routed to the old surface for one frame — it is dropped,
        // which is fine for a frame-rate equal to the user rotating their phone.
        imageReader = newReader
        try {
            currentReader?.close()
        } catch (_: Throwable) {
        }
        Log.i(TAG, "Screen capture resized to ${size.x}x${size.y}")
    }

    private fun stopProjection() {
        releaseProjection()
        stopSelf()
    }

    private fun releaseProjection() {
        ready = false
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        try {
            mediaProjection?.stop()
        } catch (_: Throwable) {
        }
        mediaProjection = null
        instance = null
        Log.i(TAG, "Screen capture released")
    }

    override fun onDestroy() {
        releaseProjection()
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun screenSize(): android.graphics.Point {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val point = android.graphics.Point()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.let { point.set(it.width(), it.height()) }
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(point)
        }
        return point
    }

    /**
     * Marks the current time as the frame boundary. Frames captured before this
     * point (e.g. containing overlay windows) are discarded by [captureFrame].
     * Call this AFTER hiding overlay windows.
     */
    fun markFrameBoundary() {
        acceptAfterNs = System.nanoTime()
    }

    /** Returns the newest screen frame captured at or after the last boundary. */
    suspend fun captureFrame(): Bitmap? = withContext(Dispatchers.Default) {
        val reader = imageReader ?: return@withContext null
        val deadline = System.currentTimeMillis() + CAPTURE_TIMEOUT_MS
        var timedOut = false
        while (!timedOut) {
            val image = reader.acquireLatestImage()
            if (image != null) {
                if (image.timestamp >= acceptAfterNs) {
                    val bitmap = imageToBitmap(image)
                    image.close()
                    return@withContext bitmap
                }
                image.close()
            }
            timedOut = System.currentTimeMillis() > deadline
            if (!timedOut) {
                delay(FRAME_POLL_DELAY_MS)
            }
        }
        Log.w(TAG, "Timed out waiting for a fresh frame")
        null
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width

        val padded = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        padded.copyPixelsFromBuffer(buffer)

        if (rowPadding > 0) {
            val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            padded.recycle()
            return cropped
        }
        return padded
    }

    companion object {
        const val ACTION_START = "app.mangajisho.capture.START"
        const val ACTION_STOP = "app.mangajisho.capture.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val NOTIFICATION_ID = 42
        private const val CAPTURE_TIMEOUT_MS = 3000L
        private const val FRAME_POLL_DELAY_MS = 25L
        private const val TAG = "ScreenCaptureService"

        @Volatile
        var instance: ScreenCaptureService? = null
            private set

        @Volatile
        private var permissionDenied = false

        val isReady: Boolean
            get() = instance?.isReadyInternal() == true

        fun resetPermissionState() {
            permissionDenied = false
        }

        fun notifyPermissionDenied() {
            permissionDenied = true
        }

        /** Returns true once the projection is ready, or false if denied/timed out. */
        suspend fun awaitReady(timeoutMs: Long): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                if (permissionDenied) return false
                if (isReady) return true
                delay(100)
            }
            return false
        }

        fun markFrameBoundary() {
            instance?.markFrameBoundary()
        }

        suspend fun captureFrame(): Bitmap? = instance?.captureFrame()
    }

    private fun isReadyInternal(): Boolean = ready
}