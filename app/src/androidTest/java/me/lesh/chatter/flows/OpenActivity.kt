package me.lesh.chatter.flows

import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.onMain

/** The main window on screen, which is another one after the phone was turned. */
internal fun activity(): MainActivity? = windowIn(listOf(Stage.RESUMED))

/** The main window, also once the app was left. */
internal fun activityOrLeftOne(): MainActivity? = windowIn(Stage.entries - Stage.DESTROYED)

private fun windowIn(stages: List<Stage>): MainActivity? = onMain {
    stages.flatMap(ActivityLifecycleMonitorRegistry.getInstance()::getActivitiesInStage).firstNotNullOfOrNull { it as? MainActivity }
}
