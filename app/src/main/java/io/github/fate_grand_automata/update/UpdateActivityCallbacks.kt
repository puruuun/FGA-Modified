package io.github.fate_grand_automata.update

import android.app.Activity
import android.app.Application
import android.os.Bundle

class UpdateActivityCallbacks(private val coordinator: UpdateCoordinator) : Application.ActivityLifecycleCallbacks {
    override fun onActivityStarted(activity: Activity) = coordinator.onActivityStarted()

    override fun onActivityStopped(activity: Activity) =
        coordinator.onActivityStopped(activity.isChangingConfigurations)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}
