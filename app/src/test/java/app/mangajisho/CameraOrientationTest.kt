package app.mangajisho

import app.mangajisho.ui.ocr.CameraOrientation
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Physical-orientation tracking for the camera stage: the 90° snap with its
 * boundary dead zone, and the verbatim CameraX angle→Surface-rotation
 * mapping that makes captures upright as the phone was HELD (rotation lock
 * or not).
 *
 * Bucket ranges (naive snap): 0 covers [315,360)∪[0,45), 90 covers [45,135),
 * 180 covers [135,225), 270 covers [225,315).
 */
class CameraOrientationTest {

    // ------------------------------------------------------------------
    // Snapping: buckets, unknown readings, hysteresis
    // ------------------------------------------------------------------

    @Test
    fun snapsToTheNearestQuadrant() {
        assertEquals(0, CameraOrientation.snapAngle(0, CameraOrientation.UNKNOWN))
        assertEquals(0, CameraOrientation.snapAngle(44, CameraOrientation.UNKNOWN))
        assertEquals(90, CameraOrientation.snapAngle(46, CameraOrientation.UNKNOWN))
        assertEquals(90, CameraOrientation.snapAngle(89, CameraOrientation.UNKNOWN))
        assertEquals(90, CameraOrientation.snapAngle(134, CameraOrientation.UNKNOWN))
        assertEquals(180, CameraOrientation.snapAngle(135, CameraOrientation.UNKNOWN))
        assertEquals(180, CameraOrientation.snapAngle(224, CameraOrientation.UNKNOWN))
        assertEquals(270, CameraOrientation.snapAngle(226, CameraOrientation.UNKNOWN))
        assertEquals(270, CameraOrientation.snapAngle(314, CameraOrientation.UNKNOWN))
        assertEquals(0, CameraOrientation.snapAngle(315, CameraOrientation.UNKNOWN))
        assertEquals(0, CameraOrientation.snapAngle(359, CameraOrientation.UNKNOWN))
    }

    @Test
    fun unknownReadingsNeverMoveTheState() {
        // Flat on a table: keep the last known orientation rather than
        // guessing, and do not invent one when there is no history.
        assertEquals(90, CameraOrientation.snapAngle(CameraOrientation.UNKNOWN, 90))
        assertEquals(
            CameraOrientation.UNKNOWN,
            CameraOrientation.snapAngle(CameraOrientation.UNKNOWN, CameraOrientation.UNKNOWN)
        )
    }

    @Test
    fun boundaryDeadZoneKeepsTheCurrentBucket() {
        // 50° is past the naive 45° boundary but only 40° from 90's centre —
        // still inside the 10° dead zone: keep 0. At 60° (30° from 90's
        // centre) the snap switches.
        assertEquals(0, CameraOrientation.snapAngle(50, 0))
        assertEquals(90, CameraOrientation.snapAngle(60, 0))
        // Same dead zone on the way back: leaving 90 for 270 (the 225°
        // boundary) also needs the reading 10° into 270's bucket — 230 is
        // 40° from 270's centre and keeps 90, 240 switches.
        assertEquals(90, CameraOrientation.snapAngle(230, 90))
        assertEquals(270, CameraOrientation.snapAngle(240, 90))
    }

    @Test
    fun deadZoneCannotFlapAtTheBoundary() {
        // A phone held near 45° — the worst case. Each new bucket requires
        // the reading to be 10° inside it, so a ±few-degree wiggle around
        // the boundary never produces a rotation flip-flop.
        var last = 0
        // Wiggle 44↔46 with the state at 0: 46 is in the dead zone, stays 0.
        for (angle in intArrayOf(44, 46, 44, 46)) {
            last = CameraOrientation.snapAngle(angle, last)
            assertEquals(0, last)
        }
        // Cross properly into the 90 bucket and wiggle back at the boundary
        // without falling out.
        last = CameraOrientation.snapAngle(80, last)
        assertEquals(90, last)
        for (angle in intArrayOf(46, 44, 46)) {
            last = CameraOrientation.snapAngle(angle, last)
            assertEquals(90, last)
        }
    }

    @Test
    fun wraparoundAt360BehavesLikeZero() {
        // 359 is 1° from 0's centre, not near any boundary: switches
        // immediately even coming from 270.
        assertEquals(0, CameraOrientation.snapAngle(359, 270))
        // 316 is just past the 315° boundary (44° from 0's centre): dead
        // zone — keep 270. 325 is 35° from 0's centre: switch.
        assertEquals(270, CameraOrientation.snapAngle(316, 270))
        assertEquals(0, CameraOrientation.snapAngle(325, 270))
    }

    // ------------------------------------------------------------------
    // Angle -> Surface rotation (verbatim CameraX mapping)
    // ------------------------------------------------------------------

    @Test
    fun surfaceRotationMatchesCameraxSnapToSurfaceRotation() {
        // Verbatim from androidx.camera.core.UseCase.snapToSurfaceRotation:
        // the officially recommended pairing with setTargetRotation.
        assertEquals(Surface.ROTATION_0, CameraOrientation.surfaceRotation(0))
        assertEquals(Surface.ROTATION_270, CameraOrientation.surfaceRotation(90))
        assertEquals(Surface.ROTATION_180, CameraOrientation.surfaceRotation(180))
        assertEquals(Surface.ROTATION_90, CameraOrientation.surfaceRotation(270))
        // Unknown angles degrade to upright, never to garbage.
        assertEquals(Surface.ROTATION_0, CameraOrientation.surfaceRotation(-1))
    }

    @Test
    fun landscapeHoldsMapToOpposingOutputRotations() {
        // The two sideways grips map to rotations 180° apart, so the baked
        // rotationDegrees differs by 180 between them — that is what keeps
        // text upright instead of upside-down for BOTH landscape grips.
        val leftGrip = CameraOrientation.surfaceRotation(90)
        val rightGrip = CameraOrientation.surfaceRotation(270)
        assertEquals(180, Math.floorMod(leftGrip - rightGrip, 4) * 90)
    }

    // ------------------------------------------------------------------
    // UI rotation delta (controls cluster + capture settle-in)
    // ------------------------------------------------------------------

    @Test
    fun uiDeltaIsZeroWhenTheDisplayFollowsTheDevice() {
        // Auto-rotate on: physical == display in every grip → nothing to
        // indicate or animate.
        assertEquals(0, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_0, Surface.ROTATION_0))
        assertEquals(0, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_90, Surface.ROTATION_90))
        assertEquals(0, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_180, Surface.ROTATION_180))
    }

    @Test
    fun lockedDisplaySidewaysGripRotatesTheUiBy90() {
        // Display locked portrait (ROTATION_0).
        // Left side at top (angle 90 → target ROTATION_270): the phone's top
        // edge points RIGHT physically, screen-up points physically left, so
        // upright-to-the-grip icons must rotate CCW (-90).
        assertEquals(-90, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_270, Surface.ROTATION_0))
        // Right side at top (angle 270 → target ROTATION_90): screen-up
        // points physically right → icons rotate CW (+90).
        assertEquals(90, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_90, Surface.ROTATION_0))
    }

    @Test
    fun upsideDownGripRotatesTheUiBy180() {
        val delta = CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_180, Surface.ROTATION_0)
        assertEquals(180, Math.abs(delta))
    }

    @Test
    fun deltaWrapsAroundTheRotationValues() {
        // The signed diff is taken in surface-rotation space with wrapping:
        // a target of ROTATION_0 under a landscape display is a -90 UI
        // rotation, not a +270 one (same end angle, sane animation path).
        assertEquals(-90, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_0, Surface.ROTATION_90))
        assertEquals(-90, CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_90, Surface.ROTATION_180))
        assertEquals(180, Math.abs(CameraOrientation.rotationDeltaDegrees(Surface.ROTATION_0, Surface.ROTATION_180)))
    }
}
