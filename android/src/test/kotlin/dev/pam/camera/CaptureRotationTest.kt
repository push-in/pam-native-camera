package dev.pam.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureRotationTest {
    @Test
    fun deviceDegreesMapToTheRotationOfTheirQuadrant() {
        // The boundaries of CameraX's orientation and rotation guide.
        val expected = mapOf(
            0 to Surface.ROTATION_0,
            44 to Surface.ROTATION_0,
            45 to Surface.ROTATION_270,
            134 to Surface.ROTATION_270,
            135 to Surface.ROTATION_180,
            224 to Surface.ROTATION_180,
            225 to Surface.ROTATION_90,
            314 to Surface.ROTATION_90,
            315 to Surface.ROTATION_0,
            359 to Surface.ROTATION_0,
            360 to Surface.ROTATION_0,
        )
        for ((degrees, rotation) in expected) {
            assertEquals("$degrees degrees", rotation, CaptureRotation.fromDeviceDegrees(degrees))
        }
    }
}
