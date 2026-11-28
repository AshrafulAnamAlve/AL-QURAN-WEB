package com.alquran.mobile;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.UserManager;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Native Waqt Alarm Scheduler using Android AlarmManager.setAlarmClock().
 *
 * Built for deep sleep resilience and multi-month background independence:
 *  1. Uses setAlarmClock() (exempt from Doze mode & App Standby buckets) with safe
 *     fallback to setExactAndAllowWhileIdle() -> setAndAllowWhileIdle().
 *  2. Stores configuration, cached API schedules, and active alarms in Device Protected
 *     Storage (API 24+) so Direct Boot (LOCKED_BOOT_COMPLETED) succeeds before unlock.
 *  3. Rolling 14-day schedule powered by cached API timetables + on-device astronomical
 *     PrayerTimeCalculator, so prayers NEVER drift seasonally or run out even if the app
 *     is not opened for months or years without internet.
 *  4. Self-healing checkAndReplenishAlarms() detects both low future counts (< 25 alarms)
 *     and OS/OEM-cleared PendingIntents (FLAG_NO_CREATE) and repairs them automatically.
 */
public class WaqtAlarmScheduler {
    private static final String TAG = "WaqtAlarmScheduler";
    static final String PREFS_NAME = "alquran_waqt_alarms_prefs";
    static final String KEY_ALARMS_JSON = "saved_waqt_alarms";
    static final String KEY_CONFIG_JSON = "saved_waqt_config";
    static final String KEY_API_DAYS_JSON = "saved_waqt_api_days";
    static final String KEY_LAST_FIRED_JSON = "last_waqt_fired";
    private static final String KEY_MIGRATED_DP = "migrated_to_dp";

    public static final int ROLLING_DAYS_AHEAD = 14;
    public static final int REPLENISH_THRESHOLD_ALARMS = 25;
    public static final int TEST_ALARM_ID = 99999;
    private static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;

    public static class AlarmItem {
        public int id;
        public String name;
        public long triggerAtMillis;
        public String title;
        public String body;

        public AlarmItem(int id, String name, long triggerAtMillis, String title, String body) {
            this.id = id;
            this.name = name;
            this.triggerAtMillis = triggerAtMillis;
            this.title = title;
            this.body = body;
        }

        public JSONObject toJson() {
            try {
                JSONObject obj = new JSONObject();
                obj.put("id", id);
                obj.put("name", name);
                obj.put("triggerAtMillis", triggerAtMillis);
                obj.put("title", title);
                obj.put("body", body);
                return obj;
            } catch (Exception e) {
                return null;
            }
        }

        public static AlarmItem fromJson(JSONObject obj) {
            try {
                int id = obj.getInt("id");
                String name = obj.optString("name", "");
                long trigger = obj.getLong("triggerAtMillis");
                String title = obj.optString("title", "");
                String body = obj.optString("body", "");
                return new AlarmItem(id, name, trigger, title, body);
            } catch (Exception e) {
                return null;
            }
        }
    }

    public static class WaqtConfig {
        public boolean configured = false;
        public double latitude = 23.81;
        public double longitude = 90.41;
        public String city = "Dhaka";
        public int methodId = 1;
        public int school = 1;
        public String timezoneId = "Asia/Dhaka";
        public boolean isBn = true;
        public boolean enabled = true;
        public boolean autoPlayAdhan = true;
        public boolean defaultMuted = false;
        public float volume = 0.8f;
        public boolean fajr = true;
        public boolean sunrise = false;
        public boolean dhuhr = true;
        public boolean asr = true;
        public boolean maghrib = true;
        public boolean isha = true;

        public boolean isAnyAlertActive() {
            return enabled || autoPlayAdhan;
        }

        public boolean isPrayerEnabled(String key) {
            if (!isAnyAlertActive() || key == null) return false;
            switch (key.toLowerCase(Locale.US)) {
                case "fajr": return fajr;
                case "sunrise": return sunrise;
                case "dhuhr": return dhuhr;
                case "asr": return asr;
                case "maghrib": return maghrib;
                case "isha": return isha;
                default: return false;
            }
        }

        public JSONObject toJson() {
            try {
                JSONObject obj = new JSONObject();
                obj.put("configured", configured);
                obj.put("latitude", latitude);
                obj.put("longitude", longitude);
                obj.put("city", city);
                obj.put("methodId", methodId);
                obj.put("school", school);
                obj.put("timezoneId", timezoneId);
                obj.put("isBn", isBn);
                obj.put("enabled", enabled);
                obj.put("autoPlayAdhan", autoPlayAdhan);
                obj.put("defaultMuted", defaultMuted);
                obj.put("volume", (double) volume);
                obj.put("fajr", fajr);
                obj.put("sunrise", sunrise);
                obj.put("dhuhr", dhuhr);
                obj.put("asr", asr);
                obj.put("maghrib", maghrib);
                obj.put("isha", isha);
                return obj;
            } catch (Exception e) {
                return null;
            }
        }

        public static WaqtConfig fromJson(JSONObject obj) {
            WaqtConfig cfg = new WaqtConfig();
            if (obj == null) return cfg;
            cfg.configured = obj.optBoolean("configured", true);
            cfg.latitude = obj.optDouble("latitude", 23.81);
            cfg.longitude = obj.optDouble("longitude", 90.41);
            cfg.city = obj.optString("city", "Dhaka");
            cfg.methodId = obj.optInt("methodId", 1);
            cfg.school = obj.optInt("school", 1);
            cfg.timezoneId = obj.optString("timezoneId", TimeZone.getDefault().getID());
            cfg.isBn = obj.optBoolean("isBn", true);
            cfg.enabled = obj.optBoolean("enabled", true);
            cfg.autoPlayAdhan = obj.optBoolean("autoPlayAdhan", true);
            cfg.defaultMuted = obj.optBoolean("defaultMuted", false);
            cfg.volume = (float) obj.optDouble("volume", 0.8);
            cfg.fajr = obj.optBoolean("fajr", true);
            cfg.sunrise = obj.optBoolean("sunrise", false);
            cfg.dhuhr = obj.optBoolean("dhuhr", true);
            cfg.asr = obj.optBoolean("asr", true);
            cfg.maghrib = obj.optBoolean("maghrib", true);
            cfg.isha = obj.optBoolean("isha", true);
            return cfg;
        }
    }

    /**
     * Returns Device Protected Storage context on Android N+ so receivers work even on
     * LOCKED_BOOT_COMPLETED before the user unlocks the phone.
     */
    public static Context getStorageContext(Context context) {
        if (context == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Context dpContext = context.isDeviceProtectedStorage()
                    ? context
                    : context.createDeviceProtectedStorageContext();
            if (!context.isDeviceProtectedStorage() && isUserUnlocked(context)) {
                SharedPreferences dpPrefs = dpContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                if (!dpPrefs.getBoolean(KEY_MIGRATED_DP, false)) {
                    try {
                        dpContext.moveSharedPreferencesFrom(context, PREFS_NAME);
                    } catch (Exception ignored) {}
                    dpPrefs.edit().putBoolean(KEY_MIGRATED_DP, true).apply();
                }
            }
            return dpContext;
        }
        return context;
    }

    private static boolean isUserUnlocked(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
                return um == null || um.isUserUnlocked();
            } catch (Exception ignored) {
                return false;
            }
        }
        return true;
    }

    /**
     * Legacy entry point used by simple callers and tests: schedules given future alarms.
     * Special handling: a standalone test alarm (id == 99999 or name == "test") is scheduled
     * without wiping existing prayer alarms or overwriting saved Waqt state.
     */
    public static int scheduleAlarms(Context context, List<AlarmItem> alarms) {
        return scheduleAlarmsWithMetadata(context, alarms, null, null);
    }

    public static int scheduleAlarmsWithMetadata(
            Context context,
            List<AlarmItem> incomingAlarms,
            WaqtConfig config,
            Map<String, List<AlarmItem>> apiDays) {
        if (context == null) return 0;

        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return 0;

        long now = System.currentTimeMillis();

        // Check if this call is purely the 10-second Deep-Sleep Test button
        if (incomingAlarms != null
                && incomingAlarms.size() == 1
                && config == null
                && (incomingAlarms.get(0).id == TEST_ALARM_ID
                        || "test".equalsIgnoreCase(incomingAlarms.get(0).name))) {
            AlarmItem testItem = incomingAlarms.get(0);
            if (testItem.triggerAtMillis > now + 1000L) {
                boolean ok = scheduleSingleAlarm(context, alarmManager, testItem);
                return ok ? 1 : 0;
            }
            return 0;
        }

        if (config != null) {
            config.configured = true;
            saveConfig(context, config);
        }

        if (apiDays != null && !apiDays.isEmpty()) {
            mergeAndSaveApiDays(context, apiDays, now);
        }

        WaqtConfig effectiveConfig = (config != null) ? config : loadConfig(context);
        if (effectiveConfig.configured && !effectiveConfig.isAnyAlertActive()) {
            cancelAllAlarms(context);
            return 0;
        }

        // Build complete rolling 14-day plan combining incoming alarms, cached API days,
        // and on-device astronomical PrayerTimeCalculator so cross-month & offline gaps never happen.
        List<AlarmItem> plan = buildRollingAlarmPlan(context, now, ROLLING_DAYS_AHEAD, incomingAlarms);

        if (plan.isEmpty()) {
            Log.w(TAG, "No future alarms to schedule; keeping existing valid alarms intact.");
            return 0;
        }

        // Cancel previous alarms first to ensure clean state
        cancelScheduledAlarmIntentsOnly(context);

        List<AlarmItem> scheduledList = new ArrayList<>();
        int scheduledCount = 0;

        for (AlarmItem alarm : plan) {
            if (alarm.triggerAtMillis <= now + 5000L) {
                continue;
            }
            if (scheduleSingleAlarm(context, alarmManager, alarm)) {
                scheduledList.add(alarm);
                scheduledCount++;
            }
        }

        saveAlarmsToPrefs(context, scheduledList);
        Log.i(TAG, "Successfully scheduled " + scheduledCount + " Waqt alarms with setAlarmClock");
        return scheduledCount;
    }

    /**
     * Builds a complete rolling `daysAhead`-day plan starting from today in the user's timezone.
     * Priority per day:
     *  1. Cached/incoming API exact prayer entries for that YYYY-MM-DD
     *  2. Pure on-device astronomical calculation (PrayerTimeCalculator) when configured
     *  3. Legacy template projection anchored to local calendar day (never skipping tomorrow)
     */
    static List<AlarmItem> buildRollingAlarmPlan(
            Context context,
            long nowMillis,
            int daysAhead,
            List<AlarmItem> incomingAlarms) {

        WaqtConfig config = loadConfig(context);
        Map<String, List<AlarmItem>> apiCache = loadApiDays(context);
        List<AlarmItem> existingSaved = loadAlarmsFromPrefs(context);

        // Index incoming alarms by YYYY-MM-DD in target timezone
        TimeZone tz = resolveTimeZone(config.timezoneId);
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        dayFmt.setTimeZone(tz);

        Map<String, List<AlarmItem>> incomingByDate = new HashMap<>();
        if (incomingAlarms != null) {
            for (AlarmItem item : incomingAlarms) {
                if (item == null || item.id == TEST_ALARM_ID || "test".equalsIgnoreCase(item.name)) {
                    continue;
                }
                String dateKey = dayFmt.format(item.triggerAtMillis);
                List<AlarmItem> dayList = incomingByDate.get(dateKey);
                if (dayList == null) {
                    dayList = new ArrayList<>();
                    incomingByDate.put(dateKey, dayList);
                }
                dayList.add(item);
            }
        }

        List<AlarmItem> legacyTemplates = extractLegacyTemplates(existingSaved);
        List<AlarmItem> result = new ArrayList<>();
        Set<String> seenSlotKeys = new HashSet<>();

        Calendar cal = Calendar.getInstance(tz);
        cal.setTimeInMillis(nowMillis);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);

        for (int dayOffset = 0; dayOffset < daysAhead; dayOffset++) {
            int year = cal.get(Calendar.YEAR);
            int month = cal.get(Calendar.MONTH) + 1;
            int day = cal.get(Calendar.DAY_OF_MONTH);
            String dateKey = String.format(Locale.US, "%04d-%02d-%02d", year, month, day);

            List<AlarmItem> dayItems = null;

            List<AlarmItem> fromIncoming = incomingByDate.get(dateKey);
            if (fromIncoming != null && !fromIncoming.isEmpty()) {
                dayItems = filterByConfig(fromIncoming, config);
            } else {
                List<AlarmItem> fromCache = apiCache.get(dateKey);
                if (fromCache != null && !fromCache.isEmpty()) {
                    dayItems = filterByConfig(fromCache, config);
                } else if (config.configured) {
                    dayItems = computeCalculatedDayItems(year, month, day, tz, config);
                } else if (!legacyTemplates.isEmpty()) {
                    dayItems = projectTemplatesOntoDate(year, month, day, tz, legacyTemplates);
                }
            }

            if (dayItems != null) {
                for (AlarmItem item : dayItems) {
                    if (item.triggerAtMillis <= nowMillis + 10_000L) {
                        continue;
                    }
                    String slotKey = dateKey + ":" + item.name.toLowerCase(Locale.US);
                    if (seenSlotKeys.add(slotKey)) {
                        result.add(item);
                    }
                }
            }

            cal.add(Calendar.DAY_OF_MONTH, 1);
        }

        // If nothing came from dates (e.g. a unit test passed custom timestamps beyond 14 days
        // without config), retain valid future incomingAlarms directly.
        if (result.isEmpty() && incomingAlarms != null && !incomingAlarms.isEmpty()) {
            for (AlarmItem item : incomingAlarms) {
                if (item != null && item.triggerAtMillis > nowMillis + 10_000L) {
                    result.add(item);
                }
            }
        }

        Collections.sort(result, new Comparator<AlarmItem>() {
            @Override
            public int compare(AlarmItem a, AlarmItem b) {
                return Long.compare(a.triggerAtMillis, b.triggerAtMillis);
            }
        });

        return result;
    }

    private static List<AlarmItem> filterByConfig(List<AlarmItem> items, WaqtConfig config) {
        if (!config.configured) return items;
        List<AlarmItem> filtered = new ArrayList<>();
        for (AlarmItem item : items) {
            if (config.isPrayerEnabled(item.name)) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    private static List<AlarmItem> computeCalculatedDayItems(
            int year,
            int month,
            int day,
            TimeZone tz,
            WaqtConfig config) {
        PrayerTimeCalculator.DayTimes dt = PrayerTimeCalculator.calculate(
                year,
                month,
                day,
                config.latitude,
                config.longitude,
                tz,
                config.methodId,
                config.school);

        List<AlarmItem> items = new ArrayList<>();
        for (Map.Entry<String, Long> entry : dt.asOrderedMap().entrySet()) {
            String key = entry.getKey();
            if (!config.isPrayerEnabled(key)) continue;

            long triggerMillis = entry.getValue();
            int id = buildAlarmId(year, month, day, key);
            String time12En = format12h(triggerMillis, tz, false);
            String time12Bn = format12h(triggerMillis, tz, true);

            String title = buildTitle(key, time12En, time12Bn, config.isBn);
            String body = buildBody(key, config.isBn);

            items.add(new AlarmItem(id, key, triggerMillis, title, body));
        }
        return items;
    }

    private static List<AlarmItem> projectTemplatesOntoDate(
            int year,
            int month,
            int day,
            TimeZone tz,
            List<AlarmItem> templates) {
        List<AlarmItem> items = new ArrayList<>();
        Calendar src = Calendar.getInstance(tz);
        Calendar dst = Calendar.getInstance(tz);

        for (AlarmItem tpl : templates) {
            src.setTimeInMillis(tpl.triggerAtMillis);
            dst.clear();
            dst.setTimeZone(tz);
            dst.set(year, month - 1, day, src.get(Calendar.HOUR_OF_DAY), src.get(Calendar.MINUTE), src.get(Calendar.SECOND));
            dst.set(Calendar.MILLISECOND, 0);

            long triggerMillis = dst.getTimeInMillis();
            int id = buildAlarmId(year, month, day, tpl.name);
            items.add(new AlarmItem(id, tpl.name, triggerMillis, tpl.title, tpl.body));
        }
        return items;
    }

    private static List<AlarmItem> extractLegacyTemplates(List<AlarmItem> saved) {
        Map<String, AlarmItem> byName = new LinkedHashMap<>();
        if (saved != null) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                AlarmItem item = saved.get(i);
                if (item == null || item.name == null || item.name.isEmpty()) continue;
                String k = item.name.toLowerCase(Locale.US);
                if ("test".equals(k)) continue;
                if (!byName.containsKey(k)) {
                    byName.put(k, item);
                }
            }
        }
        return new ArrayList<>(byName.values());
    }

    public static int buildAlarmId(int year, int month, int day, String prayerKey) {
        int pNum = 9;
        if (prayerKey != null) {
            switch (prayerKey.toLowerCase(Locale.US)) {
                case "fajr": pNum = 1; break;
                case "sunrise": pNum = 2; break;
                case "dhuhr": pNum = 3; break;
                case "asr": pNum = 4; break;
                case "maghrib": pNum = 5; break;
                case "isha": pNum = 6; break;
                default: pNum = 9; break;
            }
        }
        int yearShort = Math.abs(year) % 100;
        return (yearShort * 100000 + month * 1000 + day * 10 + pNum) % 2147483647;
    }

    private static boolean scheduleSingleAlarm(Context context, AlarmManager alarmManager, AlarmItem alarm) {
        Intent intent = buildAlarmIntent(context, alarm);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }

        PendingIntent alarmPendingIntent = PendingIntent.getBroadcast(
                context,
                alarm.id,
                intent,
                flags
        );

        Intent showIntent = new Intent(context, MainActivity.class);
        showIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent showPendingIntent = PendingIntent.getActivity(
                context,
                alarm.id,
                showIntent,
                flags
        );

        // setAlarmClock guarantees waking device from deep Doze mode at the exact second
        AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(
                alarm.triggerAtMillis,
                showPendingIntent
        );

        try {
            alarmManager.setAlarmClock(clockInfo, alarmPendingIntent);
            return true;
        } catch (SecurityException se) {
            Log.w(TAG, "setAlarmClock restricted, falling back to setExactAndAllowWhileIdle / inexact", se);
            return scheduleExactOrInexactFallback(alarmManager, alarm.triggerAtMillis, alarmPendingIntent);
        } catch (Exception e) {
            Log.w(TAG, "setAlarmClock error, falling back", e);
            return scheduleExactOrInexactFallback(alarmManager, alarm.triggerAtMillis, alarmPendingIntent);
        }
    }

    private static boolean scheduleExactOrInexactFallback(
            AlarmManager alarmManager,
            long triggerAtMillis,
            PendingIntent alarmPendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent);
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent);
            }
            return true;
        } catch (SecurityException se2) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent);
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent);
                }
                return true;
            } catch (Exception e3) {
                Log.e(TAG, "All AlarmManager fallback paths failed", e3);
                return false;
            }
        }
    }

    static Intent buildAlarmIntent(Context context, AlarmItem alarm) {
        Intent intent = new Intent(context, WaqtAlarmReceiver.class);
        intent.setAction(WaqtAlarmReceiver.ACTION_WAQT_ALARM);
        intent.setData(Uri.parse("waqt://alarm/" + alarm.id + "/" + alarm.triggerAtMillis));
        intent.putExtra("waqt_id", alarm.id);
        intent.putExtra("waqt_name", alarm.name);
        intent.putExtra("waqt_title", alarm.title);
        intent.putExtra("waqt_body", alarm.body);
        intent.putExtra("scheduled_time", alarm.triggerAtMillis);
        return intent;
    }

    public static void cancelAllAlarms(Context context) {
        if (context == null) return;
        cancelScheduledAlarmIntentsOnly(context);
        clearAlarmsFromPrefs(context);
        Log.i(TAG, "Cancelled all previously scheduled Waqt alarms.");
    }

    private static void cancelScheduledAlarmIntentsOnly(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        List<AlarmItem> saved = loadAlarmsFromPrefs(context);

        int flags = PendingIntent.FLAG_NO_CREATE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }

        if (alarmManager != null) {
            for (AlarmItem item : saved) {
                Intent intent = buildAlarmIntent(context, item);
                PendingIntent pi = PendingIntent.getBroadcast(context, item.id, intent, flags);
                if (pi != null) {
                    alarmManager.cancel(pi);
                    pi.cancel();
                }
            }
        }
    }

    /**
     * Restores all future alarms on device reboot, app update, or time/timezone change.
     * Critically: NEVER deletes saved templates prior to replenishment!
     */
    public static void restoreAlarms(Context context) {
        if (context == null) return;

        WaqtConfig config = loadConfig(context);
        if (config.configured && !config.isAnyAlertActive()) {
            Log.i(TAG, "Alerts disabled in WaqtConfig; skipping alarm restoration.");
            return;
        }

        List<AlarmItem> saved = loadAlarmsFromPrefs(context);
        if (!config.configured && saved.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        List<AlarmItem> plan = buildRollingAlarmPlan(context, now, ROLLING_DAYS_AHEAD, null);
        if (plan.isEmpty()) {
            Log.w(TAG, "restoreAlarms found no plan items to restore.");
            return;
        }

        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;

        cancelScheduledAlarmIntentsOnly(context);

        List<AlarmItem> restoredList = new ArrayList<>();
        int restored = 0;
        for (AlarmItem alarm : plan) {
            if (alarm.triggerAtMillis > now + 5000L) {
                if (scheduleSingleAlarm(context, alarmManager, alarm)) {
                    restoredList.add(alarm);
                    restored++;
                }
            }
        }

        saveAlarmsToPrefs(context, restoredList);
        Log.i(TAG, "Restored " + restored + " future Waqt alarms via rolling 14-day plan.");
    }

    /**
     * Self-healing Auto-Replenish Engine:
     * Runs whenever an alarm fires, on reboot/time-change, and every 6 hours via WaqtReplenishWorker.
     *
     * Replenishes the full 14-day horizon when:
     *  1. Fewer than REPLENISH_THRESHOLD_ALARMS (25 = ~5 days) future alarms remain, OR
     *  2. The next upcoming alarm's PendingIntent was cleared by Android/OEM battery killers
     *     (checked via PendingIntent.FLAG_NO_CREATE).
     */
    public static boolean checkAndReplenishAlarms(Context context) {
        if (context == null) return false;

        WaqtConfig config = loadConfig(context);
        if (config.configured && !config.isAnyAlertActive()) {
            return false;
        }

        List<AlarmItem> saved = loadAlarmsFromPrefs(context);
        if (!config.configured && saved.isEmpty()) {
            return false;
        }

        long now = System.currentTimeMillis();
        int futureCount = 0;
        AlarmItem earliestFuture = null;

        for (AlarmItem item : saved) {
            if (item.triggerAtMillis > now + 30_000L) {
                futureCount++;
                if (earliestFuture == null || item.triggerAtMillis < earliestFuture.triggerAtMillis) {
                    earliestFuture = item;
                }
            }
        }

        boolean missingInOs = false;
        if (earliestFuture != null) {
            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent existingPi = PendingIntent.getBroadcast(
                    context,
                    earliestFuture.id,
                    buildAlarmIntent(context, earliestFuture),
                    flags
            );
            if (existingPi == null) {
                missingInOs = true;
                Log.w(TAG, "Detected cleared AlarmManager PendingIntent for " + earliestFuture.name + "; healing schedule.");
            }
        }

        if (futureCount < REPLENISH_THRESHOLD_ALARMS || missingInOs) {
            Log.i(TAG, "Replenishing 14-day Waqt schedule (futureCount=" + futureCount + ", missingInOs=" + missingInOs + ")");
            List<AlarmItem> plan = buildRollingAlarmPlan(context, now, ROLLING_DAYS_AHEAD, null);
            if (plan.isEmpty()) {
                return false;
            }

            AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) return false;

            cancelScheduledAlarmIntentsOnly(context);

            List<AlarmItem> scheduled = new ArrayList<>();
            for (AlarmItem item : plan) {
                if (item.triggerAtMillis > now + 5000L) {
                    if (scheduleSingleAlarm(context, alarmManager, item)) {
                        scheduled.add(item);
                    }
                }
            }

            saveAlarmsToPrefs(context, scheduled);
            Log.i(TAG, "Auto-replenished " + scheduled.size() + " Waqt alarms for the next 14 days.");
            return !scheduled.isEmpty();
        }

        return false;
    }

    public static class ScheduleStatus {
        public int futureCount;
        public long nextTriggerAtMillis;
        public String nextWaqtName = "";
        public boolean alarmClockArmed;
    }

    public static ScheduleStatus getScheduleStatus(Context context) {
        ScheduleStatus status = new ScheduleStatus();
        if (context == null) return status;

        long now = System.currentTimeMillis();
        List<AlarmItem> saved = loadAlarmsFromPrefs(context);
        AlarmItem earliest = null;

        for (AlarmItem item : saved) {
            if (item.triggerAtMillis > now) {
                status.futureCount++;
                if (earliest == null || item.triggerAtMillis < earliest.triggerAtMillis) {
                    earliest = item;
                }
            }
        }

        if (earliest != null) {
            status.nextTriggerAtMillis = earliest.triggerAtMillis;
            status.nextWaqtName = earliest.name;

            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(
                    context,
                    earliest.id,
                    buildAlarmIntent(context, earliest),
                    flags
            );
            status.alarmClockArmed = (pi != null);
        }

        return status;
    }

    // =========================================================================
    // Storage & Localization Helpers
    // =========================================================================

    public static void saveConfig(Context context, WaqtConfig config) {
        if (context == null || config == null) return;
        try {
            JSONObject obj = config.toJson();
            if (obj != null) {
                SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                prefs.edit().putString(KEY_CONFIG_JSON, obj.toString()).apply();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to save WaqtConfig", e);
        }
    }

    public static WaqtConfig loadConfig(Context context) {
        if (context == null) return new WaqtConfig();
        try {
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_CONFIG_JSON, null);
            if (json != null && !json.isEmpty()) {
                return WaqtConfig.fromJson(new JSONObject(json));
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load WaqtConfig", e);
        }
        return new WaqtConfig();
    }

    public static void mergeAndSaveApiDays(Context context, Map<String, List<AlarmItem>> newDays, long nowMillis) {
        if (context == null || newDays == null || newDays.isEmpty()) return;
        try {
            Map<String, List<AlarmItem>> merged = loadApiDays(context);

            // Compute cutoff date (2 days ago) to keep cache tidy
            TimeZone tz = resolveTimeZone(loadConfig(context).timezoneId);
            SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            dayFmt.setTimeZone(tz);
            String cutoffDate = dayFmt.format(nowMillis - 2L * ONE_DAY_MS);

            Iterator<String> it = merged.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().compareTo(cutoffDate) < 0) {
                    it.remove();
                }
            }

            merged.putAll(newDays);

            JSONObject root = new JSONObject();
            for (Map.Entry<String, List<AlarmItem>> entry : merged.entrySet()) {
                JSONArray arr = new JSONArray();
                for (AlarmItem item : entry.getValue()) {
                    JSONObject obj = item.toJson();
                    if (obj != null) arr.put(obj);
                }
                root.put(entry.getKey(), arr);
            }

            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_API_DAYS_JSON, root.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to save cached API days", e);
        }
    }

    public static Map<String, List<AlarmItem>> loadApiDays(Context context) {
        Map<String, List<AlarmItem>> map = new HashMap<>();
        if (context == null) return map;
        try {
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_API_DAYS_JSON, null);
            if (json != null && !json.isEmpty()) {
                JSONObject root = new JSONObject(json);
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String dateKey = keys.next();
                    JSONArray arr = root.optJSONArray(dateKey);
                    if (arr != null) {
                        List<AlarmItem> items = new ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) {
                            AlarmItem item = AlarmItem.fromJson(arr.optJSONObject(i));
                            if (item != null) items.add(item);
                        }
                        map.put(dateKey, items);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load cached API days", e);
        }
        return map;
    }

    public static void recordLastAlarmFired(Context context, String waqtName, long firedAtMillis) {
        if (context == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("waqtName", waqtName != null ? waqtName : "");
            obj.put("firedAtMillis", firedAtMillis);
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_LAST_FIRED_JSON, obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    static void saveAlarmsToPrefs(Context context, List<AlarmItem> alarms) {
        try {
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            JSONArray array = new JSONArray();
            for (AlarmItem item : alarms) {
                JSONObject obj = item.toJson();
                if (obj != null) {
                    array.put(obj);
                }
            }
            prefs.edit().putString(KEY_ALARMS_JSON, array.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to save alarms to SharedPreferences", e);
        }
    }

    static List<AlarmItem> loadAlarmsFromPrefs(Context context) {
        List<AlarmItem> list = new ArrayList<>();
        try {
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_ALARMS_JSON, null);
            if (json != null && !json.isEmpty()) {
                JSONArray array = new JSONArray(json);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.getJSONObject(i);
                    AlarmItem item = AlarmItem.fromJson(obj);
                    if (item != null) {
                        list.add(item);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load alarms from SharedPreferences", e);
        }
        return list;
    }

    private static void clearAlarmsFromPrefs(Context context) {
        try {
            SharedPreferences prefs = getStorageContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().remove(KEY_ALARMS_JSON).apply();
        } catch (Exception ignored) {}
    }

    public static TimeZone resolveTimeZone(String timezoneId) {
        if (timezoneId != null && !timezoneId.trim().isEmpty()) {
            TimeZone tz = TimeZone.getTimeZone(timezoneId.trim());
            if (!"GMT".equals(tz.getID()) || "GMT".equalsIgnoreCase(timezoneId.trim())) {
                return tz;
            }
        }
        return TimeZone.getDefault();
    }

    private static String format12h(long millis, TimeZone tz, boolean isBn) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(millis);
        int h24 = c.get(Calendar.HOUR_OF_DAY);
        int m = c.get(Calendar.MINUTE);
        String period = h24 >= 12 ? "PM" : "AM";
        int h12 = h24 % 12;
        if (h12 == 0) h12 = 12;
        String res = String.format(Locale.US, "%02d:%02d %s", h12, m, period);
        if (!isBn) return res;
        char[] bnDigits = new char[]{'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(res.length());
        for (int i = 0; i < res.length(); i++) {
            char ch = res.charAt(i);
            if (ch >= '0' && ch <= '9') {
                sb.append(bnDigits[ch - '0']);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    public static String buildTitle(String key, String time12En, String time12Bn, boolean isBn) {
        String lower = key != null ? key.toLowerCase(Locale.US) : "";
        if (isBn) {
            switch (lower) {
                case "fajr": return "🕌 ফজরের ওয়াক্ত হয়েছে (" + time12Bn + ")";
                case "sunrise": return "🌅 সূর্যোদয়ের সময় হয়েছে (" + time12Bn + ")";
                case "dhuhr": return "🕌 যোহর নামাজের ওয়াক্ত হয়েছে (" + time12Bn + ")";
                case "asr": return "🕌 আসর নামাজের ওয়াক্ত হয়েছে (" + time12Bn + ")";
                case "maghrib": return "🕌 মাগরিব নামাজের ওয়াক্ত হয়েছে (" + time12Bn + ")";
                case "isha": return "🕌 এশা নামাজের ওয়াক্ত হয়েছে (" + time12Bn + ")";
                default: return "🕌 নামাজের ওয়াক্ত হয়েছে (" + time12Bn + ")";
            }
        } else {
            switch (lower) {
                case "fajr": return "🕌 Fajr Prayer Time (" + time12En + ")";
                case "sunrise": return "🌅 Sunrise Time (" + time12En + ")";
                case "dhuhr": return "🕌 It is now time for Dhuhr prayer (" + time12En + ")";
                case "asr": return "🕌 It is now time for Asr prayer (" + time12En + ")";
                case "maghrib": return "🕌 It is now time for Maghrib prayer (" + time12En + ")";
                case "isha": return "🕌 It is now time for Isha prayer (" + time12En + ")";
                default: return "🕌 Prayer Time (" + time12En + ")";
            }
        }
    }

    public static String buildBody(String key, boolean isBn) {
        String lower = key != null ? key.toLowerCase(Locale.US) : "";
        if (isBn) {
            if ("fajr".equals(lower)) {
                return "আস-সালাতু খাইরুম মিনান নাওম — ঘুম থেকে সালাত উত্তম। আযান শুনতে ট্যাপ করুন।";
            }
            if ("sunrise".equals(lower)) {
                return "সূর্যোদয় হচ্ছে — ফজরের ওয়াক্ত শেষ।";
            }
            return "হাইয়া আলাস-সালাহ — সালাতের দিকে আসুন। আযান শুনতে ট্যাপ করুন।";
        } else {
            if ("fajr".equals(lower)) {
                return "As-Salatu Khayrun Minan Nawm — Prayer is better than sleep. Tap to hear Adhan.";
            }
            if ("sunrise".equals(lower)) {
                return "Sunrise has begun — Fajr window has ended.";
            }
            return "Hayya 'Alas-Salah — Come to prayer. Tap to listen to Adhan.";
        }
    }
}
