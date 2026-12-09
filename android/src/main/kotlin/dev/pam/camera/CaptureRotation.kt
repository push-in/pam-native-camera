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
