package dev.pam.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    /**
     * A portrait-only app held sideways: the display never turns, and its
     * callbacks for refresh rate, HDR or state changes keep the device's
     * rotation, so a photo taken then is not sideways.
     */
    @Test
    fun aLockedAppKeepsTheDeviceRotationAcrossDisplayCallbacks() {
        val source = CaptureRotationSource(Surface.ROTATION_0)
        assertTrue(source.onDevice(90))
        assertEquals(Surface.ROTATION_270, source.target)
        assertFalse(source.onDisplay(Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_270, source.target)
        assertFalse(source.onDevice(100))
        assertTrue(source.onDevice(350))
        assertEquals(Surface.ROTATION_0, source.target)
    }

    /**
     * UiAutomation.setRotation and the emulator turn the display while the
     * accelerometer stays still: its readings in the same quadrant keep the turn.
     */
    @Test
    fun aTurnOfTheDisplayMovesTheTargetWhileTheDeviceStaysStill() {
        val source = CaptureRotationSource(Surface.ROTATION_0)
        assertFalse(source.onDevice(0))
        assertTrue(source.onDisplay(Surface.ROTATION_90))
        assertEquals(Surface.ROTATION_90, source.target)
        assertFalse(source.onDisplay(Surface.ROTATION_90))
        assertFalse(source.onDevice(2))
        assertFalse(source.onDevice(358))
        assertEquals(Surface.ROTATION_90, source.target)
        // The device then turns: to where the display already is, then past it.
        assertFalse(source.onDevice(270))
        assertEquals(Surface.ROTATION_90, source.target)
        assertTrue(source.onDevice(90))
        assertEquals(Surface.ROTATION_270, source.target)
    }
}
