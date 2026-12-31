package me.lesh.chatter.flows

import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.onMain

/** The main window on screen, which is another one after the phone was turned. */
internal fun activity(): MainActivity? = onMain {
    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstNotNullOfOrNull { it as? MainActivity }
}
