package com.menglimi.xingyuan

internal class AppForegroundState(
    private val onChanged: (Boolean) -> Unit,
) {
    var isForeground: Boolean = false
        private set

    private var startedActivities = 0

    fun onActivityStarted() {
        startedActivities += 1
        if (!isForeground) {
            isForeground = true
            onChanged(true)
        }
    }

    fun onActivityStopped(isChangingConfigurations: Boolean) {
        if (startedActivities > 0) startedActivities -= 1
        if (startedActivities == 0 && isForeground && !isChangingConfigurations) {
            isForeground = false
            onChanged(false)
        }
    }
}
