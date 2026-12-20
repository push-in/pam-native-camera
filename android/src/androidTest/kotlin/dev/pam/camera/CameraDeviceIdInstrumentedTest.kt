@file:Suppress("DEPRECATION") // Camera2CameraInfo: the pre-1.7 API the ids are compared against.

package dev.pam.camera

import android.Manifest
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.pam.nativeapp.modules.ModuleResultStatus
import dev.pam.nativeapp.protocol.WireMap
import dev.pam.nativeapp.protocol.WireValue
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The ids `devices` reports are the Camera2 ids PHP passes back as `deviceId`:
 * they must stay the ones CameraX 1.6 reported (Camera2CameraInfo), and every
 * one of them must open that very camera, also when the view switches from
 * one camera to another.
 *
 * Needs an emulator with at least an emulated back camera
 * (`-camera-back emulated`); with `-camera-front emulated` too, it also
 * switches between the two.
 */
@RunWith(AndroidJUnit4::class)
class CameraDeviceIdInstrumentedTest {
    @get:Rule
    val cameraPermission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    @OptIn(ExperimentalCamera2Interop::class)
    fun devicesReportTheCamera2IdOfEveryCamera() {
        val rows = devices()
        assertTrue("devices lists at least the emulated back camera: $rows", rows.isNotEmpty())

        val infos = ProcessCameraProvider.getInstance(context).get(10, TimeUnit.SECONDS).availableCameraInfos
        val before = infos.take(rows.size).map { Camera2CameraInfo.from(it).cameraId }
        assertEquals("the ids are the ones Camera2CameraInfo (CameraX 1.6) reported, in the same order", before, rows.map { it.id })

        val manager = context.getSystemService(CameraManager::class.java)
        val camera2Ids = manager.cameraIdList.toSet()
        rows.forEach { row ->
            assertTrue("${row.id} is a Camera2 id ($camera2Ids)", row.id in camera2Ids)
            val lens = manager.getCameraCharacteristics(row.id).get(CameraCharacteristics.LENS_FACING)
            val facing = when (lens) {
                CameraCharacteristics.LENS_FACING_FRONT -> 2L
                CameraCharacteristics.LENS_FACING_BACK -> 1L
                else -> 3L
            }
            assertEquals("the facing of ${row.id} matches Camera2's LENS_FACING", facing, row.facing)
            assertEquals("Camera ${row.id}", row.name)
        }
    }

    @Test
    fun everyListedCameraOpensByIdAndTakesAPhotoAcrossSwitches() {
        val ids = devices().map { it.id }
        assertTrue("devices lists a camera", ids.isNotEmpty())
        // There and back again: with two cameras, back -> front -> back on one view.
        val order = if (ids.size > 1) ids + ids.first() else ids
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            lateinit var activity: CameraTestActivity
            lateinit var view: View
            val factory = CameraViewFactory(context)
            scenario.onActivity {
                activity = it
                view = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                factory.update(view, mapOf("deviceId" to WireValue.Text(order.first())))
                it.setContentView(view)
            }
            awaitEvent(events, "the camera ${order.first()} binds", 2)
            order.forEachIndexed { index, id ->
                if (index > 0) {
                    val seen = events.size
                    instrumentation.runOnMainSync { factory.update(view, props(id, photo = index.toLong())) }
                    awaitEvent(events, "the view switches to camera $id", 2, after = seen)
                }
                assertEquals("the bound camera is the one asked for", id, boundCameraId(view))
                val seen = events.size
                instrumentation.runOnMainSync { factory.update(view, props(id, photo = index + 1L)) }
                val saved = awaitEvent(events, "camera $id saves photo ${index + 1}", 4, after = seen)
                val path = (saved["path"] as? WireValue.Text)?.value
                assertNotNull("photo of camera $id has a path: $saved", path)
                val file = File(activity.filesDir, "pam-files/$path")
                assertTrue("photo of camera $id exists and is not empty: $file", file.isFile && file.length() > 0)
            }
        }
    }

    @Test
    fun anUnknownIdReportsTheCameraAsUnavailable() {
        val events = CopyOnWriteArrayList<Map<String, WireValue>>()
        ActivityScenario.launch(CameraTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                val factory = CameraViewFactory(context)
                val view = factory.create(it) { payload -> events.add(WireMap.decode(payload)) }
                factory.update(view, props("pam-qa-no-such-camera"))
                it.setContentView(view)
            }
            awaitTrue("an error event names the unknown id: $events") {
                events.any { event ->
                    (event["event"] as? WireValue.Integer)?.value == 11L &&
                        event.values.any { (it as? WireValue.Text)?.value?.contains("pam-qa-no-such-camera") == true }
                }
            }
            assertTrue(
                "no camera binds for an unknown id: $events",
                events.none { (it["event"] as? WireValue.Integer)?.value == 2L },
            )
        }
    }

    private class Device(val id: String, val name: String, val facing: Long)

    private fun props(id: String, photo: Long = 0): Map<String, WireValue> = mapOf(
        "deviceId" to WireValue.Text(id),
        "photoRevision" to WireValue.Integer(photo),
    )

    private fun devices(): List<Device> {
        val done = CountDownLatch(1)
        var status: ModuleResultStatus? = null
        var payload = ByteArray(0)
        CameraModule(context).invoke("devices", ByteArray(0)) { result, bytes ->
            status = result
            payload = bytes
            done.countDown()
        }
        assertTrue("devices answers", done.await(10, TimeUnit.SECONDS))
        val values = WireMap.decode(payload)
        assertEquals("devices succeeds: $values", ModuleResultStatus.SUCCESS, status)
        val rows = JSONArray((values["json"] as WireValue.Text).value)
        return (0 until rows.length()).map { index ->
            rows.getJSONObject(index).let { Device(it.getString("id"), it.getString("name"), it.getLong("facing")) }
        }
    }

    /** The Camera2 id of the camera the view bound (CameraHost keeps it private). */
    private fun boundCameraId(view: View): String? {
        var id: String? = null
        instrumentation.runOnMainSync {
            val field = view.javaClass.getDeclaredField("camera").apply { isAccessible = true }
            id = (field.get(view) as? Camera)?.cameraInfo?.let { Camera2Interop.getCameraId(it) }
        }
        return id
    }

    /** The first event `code` after index `after`; fails on a camera error event (11). */
    private fun awaitEvent(
        events: List<Map<String, WireValue>>,
        description: String,
        code: Long,
        after: Int = 0,
    ): Map<String, WireValue> {
        var found: Map<String, WireValue>? = null
        awaitTrue(description) {
            val tail = events.drop(after)
            tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == 11L }?.let { error ->
                throw AssertionError("$description: the camera reported $error")
            }
            found = tail.firstOrNull { (it["event"] as? WireValue.Integer)?.value == code }
            found != null
        }
        return found!!
    }

    private fun awaitTrue(description: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        throw AssertionError("timed out: $description\n--- logcat (warnings and errors, last 60 lines) ---\n${recentLog()}")
    }

    private fun recentLog(): String =
        runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("logcat -d -t 60 *:W"),
            ).bufferedReader().use { it.readText() }
        }.getOrElse { "unavailable: $it" }
}
