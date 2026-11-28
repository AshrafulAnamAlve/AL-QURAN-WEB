package com.alquran.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/**
 * High-priority native BroadcastReceiver triggered by Android AlarmManager.setAlarmClock()
 * for real-time Waqt notifications.
 *
 * Key reliability guarantees:
 *  1. Properly separates PARTIAL_WAKE_LOCK (CPU) from SCREEN_BRIGHT_WAKE_LOCK | ACQUIRE_CAUSES_WAKEUP
 *     (screen wake) so WakeLock acquisition never silently falls back without waking the screen.
 *  2. Uses goAsync() + held CPU WakeLock while MediaPlayer plays Adhan chime via USAGE_ALARM,
 *     so Android does not freeze/kill the process before prepareAsync() completes.
 *  3. Respects WaqtConfig (enabled, autoPlayAdhan, defaultMuted, volume) and uses a clean
 *     notification channel setup to eliminate double-playback echo.
 *  4. Always executes self-healing WaqtAlarmScheduler.checkAndReplenishAlarms() and ensures
 *     WaqtReplenishWorker is scheduled — even when an expired (>15m) alarm is discarded.
 *  5. Dismisses all previous active Waqt notifications cleanly using getActiveNotifications().
 */
public class WaqtAlarmReceiver extends BroadcastReceiver {
    private static final String TAG = "WaqtAlarmReceiver";
    public static final String ACTION_WAQT_ALARM = "com.alquran.mobile.ACTION_WAQT_ALARM";
    public static final String CHANNEL_ID = "adhan_prayer_channel";
    public static final String CHANNEL_RT_ID = "adhan_prayer_rt_v2";
    public static final String CHANNEL_SILENT_ID = "adhan_prayer_silent_v2";
    private static final long AUDIO_HOLD_TIMEOUT_MS = 5500L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;

        final PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock cpuWakeLock = null;
        PowerManager.WakeLock screenWakeLock = null;

        if (pm != null) {
            try {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alquran:waqt_cpu");
                cpuWakeLock.setReferenceCounted(false);
                cpuWakeLock.acquire(15000L);
            } catch (Exception ignored) {}

            try {
                // Separate screen wake lock: ACQUIRE_CAUSES_WAKEUP is only valid with screen wake locks
                @SuppressWarnings("deprecation")
                int screenFlags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP;
                screenWakeLock = pm.newWakeLock(screenFlags, "alquran:waqt_screen");
                screenWakeLock.setReferenceCounted(false);
                screenWakeLock.acquire(6000L);
            } catch (Exception ignored) {}
        }

        boolean asyncHoldTransferred = false;
        final PendingResult pendingResult = goAsync();
        final PowerManager.WakeLock finalCpuLock = cpuWakeLock;
        final PowerManager.WakeLock finalScreenLock = screenWakeLock;

        try {
            int waqtId = intent.getIntExtra("waqt_id", 1000);
            String waqtName = intent.getStringExtra("waqt_name");
            String title = intent.getStringExtra("waqt_title");
            String body = intent.getStringExtra("waqt_body");
            long scheduledTime = intent.getLongExtra("scheduled_time", 0L);
            boolean isTest = intent.getBooleanExtra("is_test", false)
                    || waqtId == 9999
                    || waqtId == WaqtAlarmScheduler.TEST_ALARM_ID
                    || "test".equalsIgnoreCase(waqtName);

            long now = System.currentTimeMillis();

            // CRITICAL DEFENSE: If this alarm was delayed by power-off or airplane mode
            // and arrives more than 15 minutes past its scheduled time, DISCARD IT!
            // Still replenish future alarms before returning!
            if (!isTest && scheduledTime > 0 && Math.abs(now - scheduledTime) > 15 * 60 * 1000L) {
                Log.w(TAG, "Discarding expired Waqt alarm for " + waqtName +
                        " (scheduled=" + scheduledTime + ", now=" + now + ")");
                runSelfHealing(context);
                return;
            }

            WaqtAlarmScheduler.WaqtConfig config = WaqtAlarmScheduler.loadConfig(context);

            // Respect user's disabled master state (except explicit test alarms)
            if (!isTest && config.configured && !config.enabled && !config.autoPlayAdhan) {
                Log.i(TAG, "Notifications and auto-Adhan disabled by user; skipping display.");
                return;
            }

            if (title == null || title.trim().isEmpty()) {
                title = config.isBn ? "🕌 নামাজের ওয়াক্ত হয়েছে" : "🕌 Prayer Time";
            }
            if (body == null || body.trim().isEmpty()) {
                body = config.isBn
                        ? "হাইয়া আলাস-সালাহ — সালাতের দিকে আসুন।"
                        : "Hayya 'Alas-Salah — Come to prayer.";
            }

            ensureNotificationChannel(context);

            boolean shouldPlayAudio = isTest || (config.autoPlayAdhan && !config.defaultMuted && config.volume > 0.01f);
            boolean shouldShowNotification = isTest || !config.configured || config.enabled;

            if (shouldShowNotification) {
                NotificationManagerCompat notificationManager = NotificationManagerCompat.from(context);

                // Clean up earlier prayer notifications so only the active waqt is visible
                dismissPreviousPrayerNotifications(context, waqtId);

                Intent tapIntent = new Intent(context, MainActivity.class);
                tapIntent.setAction(Intent.ACTION_MAIN);
                tapIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                tapIntent.putExtra("waqt_name", waqtName != null ? waqtName : "");
                tapIntent.putExtra("from_notification", true);
                tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);

                int pFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    pFlags |= PendingIntent.FLAG_IMMUTABLE;
                }

                PendingIntent contentPendingIntent = PendingIntent.getActivity(
                        context,
                        waqtId,
                        tapIntent,
                        pFlags
                );

                int iconRes = context.getResources().getIdentifier("ic_stat_quran", "drawable", context.getPackageName());
                if (iconRes == 0) {
                    iconRes = context.getApplicationInfo().icon;
                }

                // Use soundless high-importance channel when MediaPlayer handles USAGE_ALARM playback
                // so there is never double audio echo; use silent channel when muted.
                String activeChannel = shouldPlayAudio ? CHANNEL_RT_ID : CHANNEL_SILENT_ID;

                NotificationCompat.Builder builder = new NotificationCompat.Builder(context, activeChannel)
                        .setSmallIcon(iconRes)
                        .setContentTitle(title)
                        .setContentText(body)
                        .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setCategory(NotificationCompat.CATEGORY_ALARM)
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                        .setAutoCancel(true)
                        .setContentIntent(contentPendingIntent)
                        .setFullScreenIntent(contentPendingIntent, true)
                        .setColor(0xFF10B981)
                        .setWhen(now)
                        .setShowWhen(true);

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && shouldPlayAudio) {
                    Uri soundUri = getAdhanSoundUri(context);
                    if (soundUri != null) {
                        builder.setSound(soundUri);
                    }
                }

                notificationManager.notify(waqtId, builder.build());
                Log.i(TAG, "Successfully fired real-time Waqt notification: " + waqtName + " (id=" + waqtId + ")");
            }

            WaqtAlarmScheduler.recordLastAlarmFired(context, waqtName, now);

            // Notify active foreground WebView if app is currently open (without polluting pending tap state)
            AndroidAlarmHelperPlugin.onAlarmFired(waqtName);

            // Always replenish schedule & verify WorkManager before completing
            runSelfHealing(context);

            // Play hardware alarm stream audio chime while holding goAsync() & CPU WakeLock
            if (shouldPlayAudio) {
                float vol = isTest ? 1.0f : Math.max(0.1f, Math.min(1.0f, config.volume));
                asyncHoldTransferred = playAlarmAudio(context, vol, new Runnable() {
                    @Override
                    public void run() {
                        releaseLocksAndFinish(finalCpuLock, finalScreenLock, pendingResult);
                    }
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Error displaying Waqt alarm notification", e);
        } finally {
            if (!asyncHoldTransferred) {
                releaseLocksAndFinish(finalCpuLock, finalScreenLock, pendingResult);
            }
        }
    }

    private static void runSelfHealing(Context context) {
        try {
            WaqtAlarmScheduler.checkAndReplenishAlarms(context);
            WaqtReplenishWorker.ensureScheduled(context);
        } catch (Exception e) {
            Log.w(TAG, "Self-healing replenish failed", e);
        }
    }

    private static void releaseLocksAndFinish(
            PowerManager.WakeLock cpuLock,
            PowerManager.WakeLock screenLock,
            PendingResult pendingResult) {
        if (cpuLock != null) {
            try {
                if (cpuLock.isHeld()) cpuLock.release();
            } catch (Exception ignored) {}
        }
        if (screenLock != null) {
            try {
                if (screenLock.isHeld()) screenLock.release();
            } catch (Exception ignored) {}
        }
        if (pendingResult != null) {
            try {
                pendingResult.finish();
            } catch (Exception ignored) {}
        }
    }

    private void dismissPreviousPrayerNotifications(Context context, int currentWaqtId) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                StatusBarNotification[] active = nm.getActiveNotifications();
                if (active != null) {
                    for (StatusBarNotification sbn : active) {
                        int id = sbn.getId();
                        if (id != currentWaqtId && id != 9999 && id != WaqtAlarmScheduler.TEST_ALARM_ID) {
                            nm.cancel(id);
                        }
                    }
                }
            }

            int[] standardWaqtIds = new int[]{1001, 1002, 1003, 1004, 1005};
            for (int id : standardWaqtIds) {
                if (id != currentWaqtId) {
                    nm.cancel(id);
                }
            }
        } catch (Exception ignored) {}
    }

    public static void ensureNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        "Adhan & Prayer Times",
                        NotificationManager.IMPORTANCE_HIGH
                );
                channel.setDescription("Real-time Waqt notifications and Adhan recitation alerts");
                channel.enableLights(true);
                channel.setLightColor(Color.parseColor("#10B981"));
                channel.enableVibration(true);
                channel.setVibrationPattern(new long[]{0, 500, 250, 500, 250, 500});
                channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                channel.setBypassDnd(true);

                Uri soundUri = getAdhanSoundUri(context);
                if (soundUri != null) {
                    AudioAttributes audioAttributes = new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .build();
                    channel.setSound(soundUri, audioAttributes);
                }

                nm.createNotificationChannel(channel);
            }

            if (nm.getNotificationChannel(CHANNEL_RT_ID) == null) {
                NotificationChannel rtChannel = new NotificationChannel(
                        CHANNEL_RT_ID,
                        "Real-Time Waqt Alarms",
                        NotificationManager.IMPORTANCE_HIGH
                );
                rtChannel.setDescription("High-priority prayer alerts routed through hardware Alarm audio stream");
                rtChannel.enableLights(true);
                rtChannel.setLightColor(Color.parseColor("#10B981"));
                rtChannel.enableVibration(true);
                rtChannel.setVibrationPattern(new long[]{0, 500, 250, 500, 250, 500});
                rtChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                rtChannel.setBypassDnd(true);
                rtChannel.setSound(null, null);
                nm.createNotificationChannel(rtChannel);
            }

            if (nm.getNotificationChannel(CHANNEL_SILENT_ID) == null) {
                NotificationChannel silentChannel = new NotificationChannel(
                        CHANNEL_SILENT_ID,
                        "Silent Prayer Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                );
                silentChannel.setDescription("Visual & vibration prayer alerts when Adhan audio is muted");
                silentChannel.enableLights(true);
                silentChannel.setLightColor(Color.parseColor("#10B981"));
                silentChannel.enableVibration(true);
                silentChannel.setVibrationPattern(new long[]{0, 350, 200, 350});
                silentChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                silentChannel.setBypassDnd(true);
                silentChannel.setSound(null, null);
                nm.createNotificationChannel(silentChannel);
            }
        }
    }

    public static Uri getAdhanSoundUri(Context context) {
        int soundResId = context.getResources().getIdentifier("adhan", "raw", context.getPackageName());
        if (soundResId != 0) {
            return Uri.parse("android.resource://" + context.getPackageName() + "/" + soundResId);
        }
        return null;
    }

    /**
     * Plays the Adhan alert audio via MediaPlayer routed to the dedicated ALARM audio stream.
     * Returns true if async completion callback has taken ownership of finishing WakeLock / PendingResult.
     */
    private boolean playAlarmAudio(Context context, float volume, final Runnable onFinished) {
        try {
            int soundResId = context.getResources().getIdentifier("adhan", "raw", context.getPackageName());
            if (soundResId == 0) return false;

            final MediaPlayer mediaPlayer = new MediaPlayer();
            Uri soundUri = Uri.parse("android.resource://" + context.getPackageName() + "/" + soundResId);
            mediaPlayer.setDataSource(context, soundUri);

            AudioAttributes audioAttributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            mediaPlayer.setAudioAttributes(audioAttributes);
            mediaPlayer.setVolume(volume, volume);
            mediaPlayer.setLooping(false);

            final Handler timeoutHandler = new Handler(Looper.getMainLooper());
            final boolean[] completed = new boolean[]{false};

            final Runnable finishOnce = new Runnable() {
                @Override
                public void run() {
                    synchronized (completed) {
                        if (completed[0]) return;
                        completed[0] = true;
                    }
                    timeoutHandler.removeCallbacksAndMessages(null);
                    try { mediaPlayer.release(); } catch (Exception ignored) {}
                    onFinished.run();
                }
            };

            timeoutHandler.postDelayed(finishOnce, AUDIO_HOLD_TIMEOUT_MS);

            mediaPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    try {
                        mp.start();
                    } catch (Exception e) {
                        finishOnce.run();
                    }
                }
            });

            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    finishOnce.run();
                }
            });

            mediaPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    finishOnce.run();
                    return true;
                }
            });

            mediaPlayer.prepareAsync();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "playAlarmAudio notice: " + e.getMessage());
            return false;
        }
    }
}
