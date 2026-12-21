package dev.pam.camera

import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import java.util.concurrent.CopyOnWriteArrayList

/** The camera view's host in tests: a lifecycle owner that is not recreated on rotation. */
class CameraTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        record("onCreate (restored ${savedInstanceState != null})", resources.configuration)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        record("onConfigurationChanged", newConfig)
    }

    override fun onDestroy() {
        record("onDestroy (changing configurations $isChangingConfigurations)", resources.configuration)
        super.onDestroy()
    }

    private fun record(event: String, configuration: Configuration) {
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay.rotation
        history.add(
            "${SystemClock.uptimeMillis()} ${Integer.toHexString(System.identityHashCode(this))} $event: " +
                "orientation ${configuration.orientation}, rotation $rotation, " +
                "${configuration.screenWidthDp}x${configuration.screenHeightDp} dp",
        )
    }

    companion object {
        /** What every instance went through, for a failure message (the CI keeps no logcat). */
        val history = CopyOnWriteArrayList<String>()
    }
}
