package dev.pam.camera

import android.Manifest
import android.app.UiAutomation
import android.content.res.Configuration
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Surface
import android.view.View
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.pam.nativeapp.protocol.WireMap
import dev.pam.nativeapp.protocol.WireValue
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * PAM's Activity handles a rotation in place (configChanges), so the camera
 * view, and the CameraX use cases it bound, outlive it. CameraX then expects
 * the app to update the use cases' targetRotation itself (CameraX
 * "Orientation and rotation", configChanges overridden): a photo taken after
 * the rotation must carry the new orientation, not the one of bind time.
 *
 * Needs an emulator with an emulated back camera (`-camera-back emulated`).
 */
@RunWith(AndroidJUnit4::class)
class CameraRotationInstrumentedTest {
    @get:Rule
    val cameraPermission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @After
    fun unfreezeRotation() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    @Test
    fun aPhotoTakenAfterARotationCarriesTheNewOrientation() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var camera: View
            val factory = CameraViewFactory(instrumentation.targetContext)
            scenario.onActivity {
                activity = it
                camera = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                it.setContentView(camera)
            }
            awaitEvent(events, "the camera binds", 2)

            val before = takePhoto(factory, camera, activity, events, revision = 1)
            val beforeDegrees = exifDegrees(before.file)

            val orientation = activity.resources.configuration.orientation
            @Suppress("DEPRECATION")
            val rotation = activity.windowManager.defaultDisplay.rotation
            instrumentation.uiAutomation.setRotation(
                if (rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180) {
                    UiAutomation.ROTATION_FREEZE_90
                } else {
                    UiAutomation.ROTATION_FREEZE_0
                },
            )
            awaitTrue("the rotation reaches the activity (orientation $orientation)") {
                activity.resources.configuration.orientation != orientation
            }
            scenario.onActivity { assertSame("the activity is updated in place", activity, it) }
            awaitTrue("the display turns (rotation $rotation)") { displayRotation(camera) != rotation }
            // The display listener's callback comes through a binder thread; a user
            // does not take the next photo within the same frame either.
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()

            val after = takePhoto(factory, camera, activity, events, revision = 2)
            val afterDegrees = exifDegrees(after.file)
            val turn = Math.floorMod(afterDegrees - beforeDegrees, 360)
            // orientationDegrees is what the plugin derived from its target rotation at
            // capture time: it tells a target that never moved from an EXIF that
            // ignored it.
            assertTrue(
                "the photo after a quarter turn must be rotated 90 degrees from the first one: " +
                    "EXIF $beforeDegrees degrees before the rotation, $afterDegrees after; " +
                    "orientationDegrees ${before.orientationDegrees} before, ${after.orientationDegrees} after; " +
                    "display rotation $rotation before, ${displayRotation(camera)} after " +
                    "(orientation ${Configuration.ORIENTATION_PORTRAIT}=portrait: $orientation before)",
                turn == 90 || turn == 270,
            )
        }
    }

    @Test
    fun aVideoRecordedAfterARotationCarriesTheNewOrientation() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var camera: View
            val factory = CameraViewFactory(instrumentation.targetContext)
            scenario.onActivity {
                activity = it
                camera = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                factory.update(camera, videoProps())
                it.setContentView(camera)
            }
            awaitEvent(events, "the camera binds for video", 2)

            val before = recordVideo(factory, camera, activity, events, revision = 1)
            val beforeDegrees = videoDegrees(before.file)

            @Suppress("DEPRECATION")
            val rotation = activity.windowManager.defaultDisplay.rotation
            instrumentation.uiAutomation.setRotation(
                if (rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180) {
                    UiAutomation.ROTATION_FREEZE_90
                } else {
                    UiAutomation.ROTATION_FREEZE_0
                },
            )
            awaitTrue("the display turns (rotation $rotation)") { displayRotation(camera) != rotation }
            scenario.onActivity { assertSame("the activity is updated in place", activity, it) }
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()

            val after = recordVideo(factory, camera, activity, events, revision = 2)
            val afterDegrees = videoDegrees(after.file)
            val turn = Math.floorMod(afterDegrees - beforeDegrees, 360)
            assertTrue(
                "the video after a quarter turn must be rotated 90 degrees from the first one: " +
                    "MP4 rotation $beforeDegrees degrees before the rotation, $afterDegrees after; " +
                    "orientationDegrees ${before.orientationDegrees} before, ${after.orientationDegrees} after; " +
                    "display rotation $rotation before, ${displayRotation(camera)} after",
                turn == 90 || turn == 270,
            )
            assertTrue(
                "orientationDegrees follows the rotation too: ${before.orientationDegrees} before, " +
                    "${after.orientationDegrees} after",
                before.orientationDegrees != null && after.orientationDegrees != null &&
                    Math.floorMod(after.orientationDegrees - before.orientationDegrees, 360L).let { it == 90L || it == 270L },
            )
        }
    }

    private class Photo(val file: File, val orientationDegrees: Long?)

    /**
     * The props of a video camera without audio, as PHP sends them on every update: a
     * prop left out takes its default, and the default mode (photo) would rebind.
     */
    private fun videoProps(record: Long = 0, stop: Long = 0): Map<String, WireValue> = mapOf(
        "mode" to WireValue.Integer(2),
        "audio" to WireValue.Flag(false),
        "recordRevision" to WireValue.Integer(record),
        "stopRevision" to WireValue.Integer(stop),
    )

    /** Starts a recording (a new recordRevision), stops it after a second and returns the saved file and its event. */
    private fun recordVideo(
        factory: CameraViewFactory,
        camera: View,
        activity: CameraTestActivity,
        events: MutableList<Map<String, WireValue>>,
        revision: Long,
    ): Photo {
        val seen = events.size
        instrumentation.runOnMainSync { factory.update(camera, videoProps(record = revision, stop = revision - 1)) }
        awaitEvent(events, "recording $revision starts", 5, after = seen)
        SystemClock.sleep(1_000)
        instrumentation.runOnMainSync { factory.update(camera, videoProps(record = revision, stop = revision)) }
        val saved = awaitEvent(events, "video $revision is saved", 6, after = seen)
        val path = (saved["path"] as? WireValue.Text)?.value
        assertNotNull("video $revision has a path: $saved", path)
        val file = File(activity.filesDir, "pam-files/$path")
        assertTrue("video $revision exists: $file", file.isFile && file.length() > 0)
        return Photo(file, (saved["orientationDegrees"] as? WireValue.Integer)?.value)
    }

    /** The rotation the MP4 asks players to apply (its orientation hint). */
    private fun videoDegrees(file: File): Int =
        MediaMetadataRetriever().run {
            try {
                setDataSource(file.path)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally {
                release()
            }
        }

    /** Asks for a photo as PHP does (a new photoRevision) and returns the saved file and its event. */
    private fun takePhoto(
        factory: CameraViewFactory,
        camera: View,
        activity: CameraTestActivity,
        events: MutableList<Map<String, WireValue>>,
        revision: Long,
    ): Photo {
        val seen = events.size
        instrumentation.runOnMainSync {
            factory.update(camera, mapOf("photoRevision" to WireValue.Integer(revision)))
        }
        val saved = awaitEvent(events, "photo $revision is saved", 4, after = seen)
        val path = (saved["path"] as? WireValue.Text)?.value
        assertNotNull("photo $revision has a path: $saved", path)
        val file = File(activity.filesDir, "pam-files/$path")
        assertTrue("photo $revision exists: $file", file.isFile)
        return Photo(file, (saved["orientationDegrees"] as? WireValue.Integer)?.value)
    }

    private fun displayRotation(view: View): Int? {
        var rotation: Int? = null
        instrumentation.runOnMainSync { rotation = view.display?.rotation }
        return rotation
    }

    private fun exifDegrees(file: File): Int =
        when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

    /** The first event `code` after index `after`; fails on a camera error event (11). */
    private fun awaitEvent(
        events: List<Map<String, WireValue>>,
        description: String,
        code: Long,
        after: Int = 0,
    ): Map<String, WireValue> {
        var found: Map<String, WireValue>? = null
        awaitTrue(description, timeoutMs = 20_000) {
            val tail = events.drop(after)
            tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == 11L }?.let { error ->
                throw AssertionError("$description: the camera reported $error")
            }
            found = tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == code }
            found != null
        }
        return found!!
    }

    private fun awaitTrue(description: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        throw AssertionError("timed out: $description\n--- logcat (warnings and errors, last 60 lines) ---\n${recentLog()}")
    }

    /** The CI keeps no logcat, so a timeout carries the device's recent warnings and errors. */
    private fun recentLog(): String =
        runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("logcat -d -t 60 *:W"),
            ).bufferedReader().use { it.readText() }
        }.getOrElse { "unavailable: $it" }
}
