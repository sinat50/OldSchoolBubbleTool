package com.sinat.osrsbubbletool

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Wakes up when a farming timer is due, and after the phone restarts or the app updates
// (which wipes alarms), or exact alarms are allowed again, so the timers can be set again.
// Only these messages are answered: other apps can send this receiver anything, and anything else is ignored.
class FarmingTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            FarmingTimers.ACTION_DONE ->
                FarmingTimers.onAlarm(context, intent.getIntExtra(FarmingTimers.EXTRA_ID, -1))
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, EXACT_ALARMS_CHANGED ->
                FarmingTimers.rescheduleAll(context)
        }
    }

    private companion object {
        // (AlarmManager's name for it is Android 12+ only, so it's written out here like in the manifest)
        const val EXACT_ALARMS_CHANGED = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
