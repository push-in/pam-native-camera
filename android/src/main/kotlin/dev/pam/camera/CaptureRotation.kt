package dev.pam.camera

import android.view.Surface

/**
 * The rotation CameraX use cases take (`targetRotation`) while PAM's
 * Activity handles rotation in place: the display's, or the device's when the
 * display does not turn (a locked orientation). CameraX "Orientation and
 * rotation", configChanges overridden.
 */
internal object CaptureRotation {
    /** `OrientationEventListener` degrees (clockwise from natural) to a `Surface.ROTATION_*`. */
    fun fromDeviceDegrees(degrees: Int): Int = when (Math.floorMod(degrees, 360)) {
        in 45 until 135 -> Surface.ROTATION_270
        in 135 until 225 -> Surface.ROTATION_180
        in 225 until 315 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }
}

/**
 * The rotation the use cases take, from two sources: the display, which turns
 * with an app that rotates (and with `UiAutomation.setRotation`, which leaves
 * the accelerometer still), and the device, which also turns when the app's
 * orientation is locked. Each source moves the target only when its own value
 * changes, and the latest change wins:
 * - a display callback also fires for refresh rate, HDR and state changes,
 *   which must not undo the device's rotation in a locked app;
 * - a sensor reading that stays in the same quadrant must not undo a turn of
 *   the display.
 */
internal class CaptureRotationSource(displayRotation: Int) {
    var target: Int = displayRotation
        private set
    private var display = displayRotation
    private var device: Int? = null

    /** The display's rotation now (`Surface.ROTATION_*`); true when the target moved. */
    fun onDisplay(rotation: Int): Boolean {
        if (rotation == display) return false
        display = rotation
        return moveTo(rotation)
    }

    /** `OrientationEventListener` degrees; true when the target moved. */
    fun onDevice(degrees: Int): Boolean {
        val rotation = CaptureRotation.fromDeviceDegrees(degrees)
        if (rotation == device) return false
        device = rotation
        return moveTo(rotation)
    }

    private fun moveTo(rotation: Int): Boolean {
        if (rotation == target) return false
        target = rotation
        return true
    }
}
