package com.du.mangajisho.capture

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/**
 * Transparent one-shot activity that requests the screen-capture consent and
 * hands the result to [ScreenCaptureService]. It exists only because the
 * media-projection consent must be launched from an Activity; the accessibility
 * service starts it via [launch].
 */
class CapturePermissionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_START
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                startForegroundService(intent)
            } else {
                ScreenCaptureService.notifyPermissionDenied()
            }
        }
        finish()
    }

    companion object {
        private const val REQUEST_CAPTURE = 1001

        fun launch(context: android.content.Context) {
            ScreenCaptureService.resetPermissionState()
            val intent = Intent(context, CapturePermissionActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}