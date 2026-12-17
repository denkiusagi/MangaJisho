package app.mangajisho.ui.ocr

import android.view.Surface
import kotlin.math.min

/**
 * Physical device orientation tracking for the camera stage — the piece the
 * *display* rotation cannot provide when the user keeps auto-rotate off (or
 * the OEM locks it): the phone can be held sideways while the activity stays
 * portrait, and the capture must still come out upright **as held**.
 *
 * The flow is the one CameraX itself documents on
 * `UseCase.snapToSurfaceRotation`: listen to
 * [android.view.OrientationEventListener] (which reads the accelerometer and
 * ignores rotation locks entirely), snap the angle to a multiple of 90°,
 * convert to a [Surface] rotation and feed it to
 * `ImageCapture.setTargetRotation`. CameraX then bakes the matching
 * `rotationDegrees` into the capture so the decoded bitmap is upright in the
 * frame the user actually held the phone in — landscape photo when the phone
 * was sideways, portrait when upright, upside-down-corrected at 180°.
 *
 * Pure JVM (no Android classes touched at runtime — the [Surface] constants
 * below are inlined at compile time) so the hysteresis and mapping are
 * unit-testable: [CameraOrientationTest].
 */
internal object CameraOrientation {

    /** [android.view.OrientationEventListener.ORIENTATION_UNKNOWN]: flat on a table. */
    const val UNKNOWN: Int = -1

    /**
     * Dead zone at the 45° bucket boundaries. A reading must be this many
     * degrees *inside* a new bucket before the snap leaves the current one,
     * so a phone held near a boundary (or the sensor's last few degrees of a
     * rotation gesture) cannot flap the capture orientation back and forth.
     */
    private const val HYSTERESIS_DEGREES = 10

    /**
     * Snaps an [android.view.OrientationEventListener] reading to 0/90/180/270,
     * keeping [lastSnapped] while the reading stays within its bucket's
     * boundary dead zone.
     *
     * Unknown readings never move the state: with the phone flat there is no
     * "as held" answer, and the previous one is the best guess.
     */
    fun snapAngle(angle: Int, lastSnapped: Int): Int {
        if (angle == UNKNOWN) return lastSnapped
        val a = ((angle % 360) + 360) % 360
        val candidate = ((a + 45) / 90 * 90) % 360
        if (lastSnapped == UNKNOWN || candidate == lastSnapped) return candidate
        val distanceFromCandidate = circularDistance(a, candidate)
        return if (distanceFromCandidate <= 45 - HYSTERESIS_DEGREES) candidate else lastSnapped
    }

    /**
     * Verbatim port of CameraX's `UseCase.snapToSurfaceRotation` (the
     * officially recommended pairing with `setTargetRotation`): converts a
     * snapped orientation angle into the [Surface] rotation whose output
     * rotation makes the image upright in that physical orientation.
     */
    fun surfaceRotation(snappedAngle: Int): Int = when (snappedAngle) {
        90 -> Surface.ROTATION_270
        180 -> Surface.ROTATION_180
        270 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }

    /**
     * How far the on-screen UI should rotate to appear upright to someone
     * holding the device in the physical orientation [targetRotation], while
     * the display itself stays at [displayRotation] (rotation locked).
     *
     * This drives TWO consumers that must always agree:
     * - the camera **controls cluster** rotates by this angle, so the icons
     *   sit upright relative to the physical grip — which is also the visual
     *   signal that a sideways shot will come out landscape;
     * - the captured photo **settles in** at this angle before animating to
     *   0: the content rotated by this amount is exactly what the preview
     *   showed, so the still visibly rotates from the framed view into its
     *   final upright orientation.
     *
     * With auto-rotate on, the display follows the device and this is 0.
     */
    fun rotationDeltaDegrees(targetRotation: Int, displayRotation: Int): Int {
        val diff = ((targetRotation - displayRotation) % 4 + 4 + 2) % 4 - 2
        return diff * 90
    }

    private fun circularDistance(a: Int, b: Int): Int {
        val d = ((a - b) % 360 + 360) % 360
        return min(d, 360 - d)
    }
}
