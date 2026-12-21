package io.github.fate_grand_automata.update

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.fate_grand_automata.ui.main.MainActivity
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerActivity

class UpdateActivityCallbacks(
    private val coordinator: UpdateCoordinator,
    private val coversScreen: (Class<out Activity>) -> Boolean = ::coversScreen,
    private val keepsEdits: (Class<out Activity>) -> Boolean = ::keepsEdits,
) : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (keepsEdits(activity.javaClass)) coordinator.onEditorCreated()
    }

    override fun onActivityStarted(activity: Activity) = coordinator.onActivityStarted(coversScreen(activity.javaClass))

    override fun onActivityStopped(activity: Activity) =
        coordinator.onActivityStopped(activity.isChangingConfigurations)

    override fun onActivityDestroyed(activity: Activity) {
        if (keepsEdits(activity.javaClass)) coordinator.onEditorDestroyed(activity.isChangingConfigurations)
    }

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    companion object {
        fun coversScreen(type: Class<out Activity>): Boolean =
            MainActivity::class.java.isAssignableFrom(type) || SkillMakerActivity::class.java.isAssignableFrom(type)

        fun keepsEdits(type: Class<out Activity>): Boolean = SkillMakerActivity::class.java.isAssignableFrom(type)
    }
}
