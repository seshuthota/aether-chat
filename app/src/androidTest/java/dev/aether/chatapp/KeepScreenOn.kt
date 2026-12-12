package dev.aether.chatapp

import android.view.WindowManager
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.rules.ExternalResource

/**
 * Keeps the screen on for a long test: with it off the phone dozes and the
 * test crawls or freezes, and on battery `svc power stayon` does nothing.
 * On every activity, not only the test's own: scripts/phone-test.sh brings
 * another one of the app's to the front.
 */
class KeepScreenOn : ExternalResource() {
    private val callback = ActivityLifecycleCallback { activity, stage ->
        if (stage == Stage.CREATED || stage == Stage.RESUMED) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun before() = ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback)

    override fun after() = ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback)
}
