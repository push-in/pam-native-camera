package dev.pam.camera

import android.Manifest
import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.pam.nativeapp.protocol.WireMap
import dev.pam.nativeapp.protocol.WireValue
import org.junit.After
import org.junit.Before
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

    @Before
    fun clearHistory() {
        CameraTestActivity.history.clear()
    }

    @After
    fun unfreezeRotation() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    @Test
    fun aPhotoTakenAfterARotationCarriesTheNewOrientation() {
        freezePortrait()
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var camera: View
            val factory = CameraViewFactory(instrumentation.targetContext)
            scenario.onActivity { activity = it }
            awaitPortrait(scenario)
            scenario.onActivity {
                camera = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                it.setContentView(camera)
            }
            awaitEvent(events, "the camera binds", 2, timeoutMs = FIRST_BIND_TIMEOUT_MS)

            val before = takePhoto(factory, camera, activity, events, revision = 1)
            val beforeDegrees = exifDegrees(before.file)

            val orientation = activity.resources.configuration.orientation
            val rotation = Surface.ROTATION_0
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
            awaitTrue("the rotation reaches the activity (orientation $orientation)") {
                activity.resources.configuration.orientation != orientation
            }
            scenario.onActivity { assertSame("the activity is updated in place\n${activityHistory()}", activity, it) }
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
                    "(orientation ${Configuration.ORIENTATION_PORTRAIT}=portrait: $orientation before)\n${activityHistory()}",
                turn == 90 || turn == 270,
            )
        }
    }

    /**
     * Portrait to upside-down portrait changes no public field of the
     * configuration (the size and orientation stay), so the activity gets no
     * onConfigurationChanged. Its window configuration does change (the display
     * rotation), and the views still get onConfigurationChanged for that
     * (ViewRootImpl compares the whole configuration). push-in/pam-team#410.
     */
    @Test
    fun aPhotoTakenAfterAHalfTurnCarriesTheNewOrientation() {
        freezePortrait()
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        val viewHistory = CopyOnWriteArrayList<String>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var camera: View
            val factory = CameraViewFactory(instrumentation.targetContext)
            scenario.onActivity { activity = it }
            awaitPortrait(scenario)
            scenario.onActivity {
                camera = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                it.setContentView(
                    FrameLayout(it).apply {
                        addView(camera)
                        addView(ConfigurationProbe(it, viewHistory), 0, 0)
                    },
                )
            }
            awaitEvent(events, "the camera binds", 2, timeoutMs = FIRST_BIND_TIMEOUT_MS)

            val before = takePhoto(factory, camera, activity, events, revision = 1)
            val beforeDegrees = exifDegrees(before.file)

            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_180)
            awaitTrue("the display turns upside down") { displayRotation(camera) == Surface.ROTATION_180 }
            scenario.onActivity { assertSame("the activity is updated in place\n${activityHistory()}", activity, it) }
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()

            val after = takePhoto(factory, camera, activity, events, revision = 2)
            val afterDegrees = exifDegrees(after.file)
            val diagnosis = "EXIF $beforeDegrees degrees before the turn, $afterDegrees after; " +
                "orientationDegrees ${before.orientationDegrees} before, ${after.orientationDegrees} after; " +
                "display rotation ${displayRotation(camera)} after\n" +
                "--- view onConfigurationChanged (uptime ms, display rotation) ---\n" +
                viewHistory.joinToString("\n") + "\n${activityHistory()}"
            assertTrue(
                "the photo after a half turn must be rotated 180 degrees from the first one: $diagnosis",
                Math.floorMod(afterDegrees - beforeDegrees, 360) == 180,
            )
            assertTrue(
                "orientationDegrees follows the half turn too: $diagnosis",
                before.orientationDegrees != null && after.orientationDegrees != null &&
                    Math.floorMod(after.orientationDegrees - before.orientationDegrees, 360L) == 180L,
            )
        }
    }

    /** Records each onConfigurationChanged a view gets, with its display's rotation then. */
    private class ConfigurationProbe(
        context: Context,
        private val history: MutableList<String>,
    ) : View(context) {
        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            history.add("${SystemClock.uptimeMillis()} rotation ${display?.rotation}, orientation ${newConfig.orientation}")
        }
    }

    @Test
    fun aVideoRecordedAfterARotationCarriesTheNewOrientation() {
        freezePortrait()
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var camera: View
            val factory = CameraViewFactory(instrumentation.targetContext)
            scenario.onActivity { activity = it }
            awaitPortrait(scenario)
            scenario.onActivity {
                camera = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                factory.update(camera, videoProps())
                it.setContentView(camera)
            }
            awaitEvent(events, "the camera binds for video", 2, timeoutMs = FIRST_BIND_TIMEOUT_MS)

            val before = recordVideo(factory, camera, activity, events, revision = 1)
            val beforeDegrees = videoDegrees(before.file)

            val rotation = Surface.ROTATION_0
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
            awaitTrue("the display turns (rotation $rotation)") { displayRotation(camera) != rotation }
            scenario.onActivity { assertSame("the activity is updated in place\n${activityHistory()}", activity, it) }
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()

            val after = recordVideo(factory, camera, activity, events, revision = 2)
            val afterDegrees = videoDegrees(after.file)
            val turn = Math.floorMod(afterDegrees - beforeDegrees, 360)
            assertTrue(
                "the video after a quarter turn must be rotated 90 degrees from the first one: " +
                    "MP4 rotation $beforeDegrees degrees before the rotation, $afterDegrees after; " +
                    "orientationDegrees ${before.orientationDegrees} before, ${after.orientationDegrees} after; " +
                    "display rotation $rotation before, ${displayRotation(camera)} after\n${activityHistory()}",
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
     * `setRotation` returns before the display turns, and before the window
     * manager has applied it: the previous test's ROTATION_UNFREEZE (auto-rotate
     * on) can still land after this freeze and turn the display to landscape a
     * few hundred milliseconds later (seen in CI). The camera view takes the
     * display's rotation when it attaches and then the accelerometer's
     * (portrait, as `setRotation` leaves it), so a view attached in landscape
     * starts at ROTATION_0 too, and the quarter turn below would not move it.
     * Both tests start from a display that stays at ROTATION_0 with
     * auto-rotate off, freezing again if it moves, or fail as a precondition.
     */
    private fun freezePortrait() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        val displays = instrumentation.targetContext.getSystemService(DisplayManager::class.java)
        val resolver = instrumentation.targetContext.contentResolver
        var state = ""
        awaitSteady({ "the display stays at ROTATION_0 with auto-rotate off ($state)" }) {
            val rotation = displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            val autoRotate = Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, -1)
            state = "display rotation $rotation, auto-rotate $autoRotate"
            rotation == Surface.ROTATION_0 && autoRotate == 0
        }
    }

    /** The activity keeps the portrait configuration and a ROTATION_0 display before the camera view attaches. */
    private fun awaitPortrait(scenario: ActivityScenario<CameraTestActivity>) {
        var state = ""
        awaitSteady({ "the activity stays in portrait at ROTATION_0 ($state)" }) {
            var portrait = false
            scenario.onActivity {
                val orientation = it.resources.configuration.orientation
                @Suppress("DEPRECATION")
                val rotation = it.windowManager.defaultDisplay.rotation
                state = "orientation $orientation (${Configuration.ORIENTATION_PORTRAIT}=portrait), display rotation $rotation"
                portrait = orientation == Configuration.ORIENTATION_PORTRAIT && rotation == Surface.ROTATION_0
            }
            portrait
        }
    }

    /**
     * Waits until `condition` has held for [STEADY_MS] in a row, freezing the
     * rotation at 0 again (at most once per [STEADY_MS]) while it does not;
     * fails as an unmet precondition.
     */
    private fun awaitSteady(description: () -> String, condition: () -> Boolean) {
        var since: Long? = null
        var frozenAt = SystemClock.uptimeMillis()
        precondition(description) {
            val now = SystemClock.uptimeMillis()
            if (condition()) {
                if (since == null) since = now
            } else {
                since = null
                if (now - frozenAt >= STEADY_MS) {
                    instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
                    frozenAt = now
                }
            }
            since?.let { now - it >= STEADY_MS } ?: false
        }
    }

    private fun precondition(description: () -> String, condition: () -> Boolean) {
        try {
            awaitTrue("", timeoutMs = 15_000, condition = condition)
        } catch (timeout: AssertionError) {
            throw AssertionError("precondition not met, the test did not run: ${description()}\n${timeout.message}")
        }
    }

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
        timeoutMs: Long = EVENT_TIMEOUT_MS,
    ): Map<String, WireValue> {
        var found: Map<String, WireValue>? = null
        awaitTrue(description, timeoutMs) {
            val tail = events.drop(after)
            tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == 11L }?.let { error ->
                throw AssertionError("$description: the camera reported $error")
            }
            found = tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == code }
            found != null
        }
        return found!!
    }

    /** Waits for `condition`; the time it took goes to logcat (tag PamCameraTest), and into the message on a timeout. */
    private fun awaitTrue(description: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < timeoutMs) {
            if (condition()) {
                if (description.isNotEmpty()) Log.i(TAG, "$description: ${SystemClock.uptimeMillis() - start} ms")
                return
            }
            SystemClock.sleep(50)
        }
        throw AssertionError("timed out after $timeoutMs ms: $description\n${activityHistory()}\n${recentLog()}")
    }

    /** The test activities' lifecycle and configurations, and the display's rotation now. */
    private fun activityHistory(): String {
        val displays = instrumentation.targetContext.getSystemService(DisplayManager::class.java)
        return "--- activity history (uptime ms, instance, event) ---\n" +
            CameraTestActivity.history.joinToString("\n") +
            "\nnow ${SystemClock.uptimeMillis()}: DisplayManager rotation ${displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation}"
    }

    /**
     * The CI keeps no logcat, so a timeout carries the device's recent camera lines
     * and its last warnings and errors (on a freshly booted emulator the latter
     * are mostly Play services).
     */
    private fun recentLog(): String =
        runCatching {
            val lines = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("logcat -d -t 2000"),
            ).bufferedReader().use { it.readLines() }
            val camera = lines.filter { CAMERA_LOG.containsMatchIn(it) }.takeLast(40)
            val warnings = lines.filter { WARNING_LOG.containsMatchIn(it) }.takeLast(20)
            "--- logcat, camera lines (last 40) ---\n${camera.joinToString("\n")}\n" +
                "--- logcat, warnings and errors (last 20) ---\n${warnings.joinToString("\n")}"
        }.getOrElse { "logcat unavailable: $it" }

    private companion object {
        const val TAG = "PamCameraTest"

        /** Most waits: a photo, a recording, a turn of the display. */
        const val EVENT_TIMEOUT_MS = 20_000L

        /**
         * The first bind of a test opens the emulated camera, which on a CI emulator
         * that has just booted competes with Play services' start-up: in run
         * 50677425453 (20 Dec 2026, the video test first, ~60 s after boot) 20 s
         * was not enough, with no camera error in logcat.
         */
        const val FIRST_BIND_TIMEOUT_MS = 45_000L

        /** How long the rotation must hold before a test starts. */
        const val STEADY_MS = 1_000L

        val CAMERA_LOG = Regex("Camera|camera|PamCameraTest")
        val WARNING_LOG = Regex(" [WEF] ")
    }
}
