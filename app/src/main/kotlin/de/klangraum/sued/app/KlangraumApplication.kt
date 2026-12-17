package de.klangraum.sued.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process entry point (WS5b).
 *
 * - Installs the single AppViewModel as WS5a's [de.klangraum.sued.ui.UiHost]
 *   before the first activity exists (MainActivity and both tiles share it).
 * - Owns the runtime permission launcher. The view model only emits a
 *   [PermissionRequest] after a conscious action with a concrete cause; this
 *   class shows the system prompt and returns the result to the view model.
 *   It never prompts on its own.
 */
class KlangraumApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val permissionLaunchers =
        mutableMapOf<ComponentActivity, ActivityResultLauncher<String>>()

    @Volatile
    private var resumedActivity: ComponentActivity? = null

    private val lifecycleCallbacks = object : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val component = activity as? ComponentActivity ?: return
            val launcher = component.registerForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                AppViewModel.getInstance(this@KlangraumApplication)
                    .onPermissionResult(granted)
            }
            permissionLaunchers[component] = launcher
        }

        override fun onActivityResumed(activity: Activity) {
            if (activity is ComponentActivity && permissionLaunchers.containsKey(activity)) {
                resumedActivity = activity
            }
        }

        override fun onActivityPaused(activity: Activity) {
            if (resumedActivity === activity) resumedActivity = null
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity is ComponentActivity) {
                permissionLaunchers.remove(activity)?.unregister()
                if (resumedActivity === activity) resumedActivity = null
            }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        val viewModel = AppViewModel.getInstance(this)
        registerActivityLifecycleCallbacks(lifecycleCallbacks)
        appScope.launch {
            viewModel.permissionRequests.collect { request ->
                val activity = resumedActivity ?: return@collect
                permissionLaunchers[activity]?.launch(request.permission)
            }
        }
    }
}