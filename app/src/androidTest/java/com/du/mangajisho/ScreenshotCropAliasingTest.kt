package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.du.mangajisho.anki.cropToScreenshot
import com.du.mangajisho.anki.encodeScreenshot
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression guard for the Anki `{screenshot}` full-screen button, which
 * silently created the card with no image.
 *
 * `cropToScreenshot` is a thin wrapper over `Bitmap.createBitmap(source, x, y,
 * w, h)`, and AOSP short-circuits that call: when the source is **immutable**
 * and the requested subset is the whole bitmap, it returns the source object
 * itself with no copy (Bitmap.java, the `!source.isMutable() && x == 0 &&
 * y == 0` branch). A frame from the accessibility screenshot is immutable
 * (`Bitmap.wrapHardwareBuffer(...).copy(config, false)`), and a full-screen
 * capture asks for exactly the whole bitmap — so `crop === frame`.
 *
 * The popup flow then recycled the frame before encoding the crop, which
 * recycled the crop too. `encodeScreenshot` swallowed the resulting
 * "Can't compress a recycled bitmap" into a null return, so the add proceeded
 * with `screenshot = null` and no host reported anything. Region captures were
 * unaffected because their subset is strictly smaller and therefore a real copy.
 *
 * Needs a real `android.graphics` (the JVM stub does not implement Bitmap), so
 * this lives in androidTest rather than beside the pure-JVM
 * `AnkiScreenshotTest`.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotCropAliasingTest {

    private fun immutableFrame(w: Int = 64, h: Int = 48): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }.copy(Bitmap.Config.ARGB_8888, false)

    @Test
    fun fullSizeCropOfAnImmutableFrameAliasesTheFrame() {
        // Pins the platform behaviour this bug depends on: if a future Android
        // stops short-circuiting, the aliasing goes away (harmlessly) and this
        // assertion will tell us to revisit the guard rather than assume.
        val frame = immutableFrame()
        try {
            val crop = cropToScreenshot(frame, Rect(0, 0, frame.width, frame.height))
            assertNotNull("full-size crop must not be null", crop)
            assertTrue(
                "expected createBitmap to return the immutable source unchanged",
                crop === frame
            )
        } finally {
            frame.recycle()
        }
    }

    @Test
    fun fullSizeCropStillEncodesAfterTheFrameIsRecycled() {
        // The regression: recycle-then-encode yields a null upload.
        val frame = immutableFrame()
        val crop = cropToScreenshot(frame, Rect(0, 0, frame.width, frame.height))
        assertNotNull(crop)

        // Encode first, then free — the order the fixed flow uses.
        val upload = encodeScreenshot(crop!!, "png", 92)
        assertNotNull("full-screen capture must produce an upload", upload)
        assertTrue("upload must carry image bytes", (upload?.bytes?.size ?: 0) > 0)
        assertTrue("upload must be a png", upload?.fileName?.endsWith(".png") == true)

        if (crop !== frame) crop.recycle()
        frame.recycle()
    }

    @Test
    fun theOldRecycleFirstOrderYieldsNoUpload() {
        // The bug itself, kept as documentation of exactly what went wrong.
        val frame = immutableFrame()
        val crop = cropToScreenshot(frame, Rect(0, 0, frame.width, frame.height))
        assertNotNull(crop)
        frame.recycle()
        assertNull(
            "recycling the frame must invalidate an aliased full-size crop",
            encodeScreenshot(crop!!, "png", 92)
        )
    }

    @Test
    fun regionCropIsACopyAndSurvivesTheFrameBeingRecycled() {
        // Why only the full-screen button was broken: a strict subset is a real
        // copy, so the old recycle-first order happened to work.
        val frame = immutableFrame(120, 90)
        val crop = cropToScreenshot(frame, Rect(10, 10, 50, 40))
        assertNotNull(crop)
        frame.recycle()
        val upload = encodeScreenshot(crop!!, "jpeg", 80)
        assertNotNull("region capture must produce an upload", upload)
        assertTrue("upload must be a jpeg", upload?.fileName?.endsWith(".jpg") == true)
        crop.recycle()
    }
}