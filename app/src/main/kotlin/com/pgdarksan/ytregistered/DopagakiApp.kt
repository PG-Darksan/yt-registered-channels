package com.pgdarksan.ytregistered

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Tracks cold-start and background-to-foreground transitions so the ToDo check-in gate
 * only opens when the user enters the app (never when navigating internally between
 * MainActivity and LockedPlayerActivity).
 */
class DopagakiApp : Application() {

    private var startedActivityCount = 0
    private var isChangingConfig = false

    override fun onCreate() {
        super.onCreate()
        pendingTodoGateCheck = true

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) {
                if (startedActivityCount == 0 && !isChangingConfig) {
                    pendingTodoGateCheck = true
                }
                startedActivityCount++
            }

            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                isChangingConfig = activity.isChangingConfigurations
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        @Volatile
        private var pendingTodoGateCheck: Boolean = true

        fun consumePendingTodoGateCheck(): Boolean {
            val shouldCheck = pendingTodoGateCheck
            pendingTodoGateCheck = false
            return shouldCheck
        }

        fun requestTodoGateRecheck() {
            pendingTodoGateCheck = true
        }
    }
}
