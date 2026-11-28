package com.alquran.mobile;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Native BroadcastReceiver that restores scheduled Waqt alarms upon device restart,
 * locked Direct Boot, app package replacement, system time/timezone change, or
 * Exact Alarm permission grant so prayer alarms ring reliably without requiring
 * the user to open the app.
 */
public class WaqtBootReceiver extends BroadcastReceiver {
    private static final String TAG = "WaqtBootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        Log.i(TAG, "WaqtBootReceiver triggered with action: " + action);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action)) {

            try {
                WaqtAlarmScheduler.restoreAlarms(context);
                WaqtReplenishWorker.ensureScheduled(context);
                Log.i(TAG, "Successfully restored Waqt alarms & background worker for action: " + action);
            } catch (Exception e) {
                Log.e(TAG, "Error restoring Waqt alarms on system event: " + action, e);
            }
        }
    }
}
