package com.alquran.mobile;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

/**
 * Periodic Android WorkManager background worker running every 6 hours.
 *
 * Guarantees long-term notification reliability even if the user does not open the app
 * for weeks or months:
 *  1. Optionally refreshes current + next month prayer timetables from the API when online.
 *  2. Always verifies that AlarmManager still holds our future Waqt PendingIntents and
 *     replenishes the rolling 14-day schedule (using cached API data + on-device astronomical
 *     PrayerTimeCalculator) so alarms never run out or get silently cleared by OEM battery managers.
 */
public class WaqtReplenishWorker extends Worker {
    private static final String TAG = "WaqtReplenishWorker";
    public static final String UNIQUE_WORK_NAME = "alquran_waqt_replenish_work";
    private static final String API_CALENDAR_URL = "https://sirajworld.runasp.net/api/prayer/calendar";

    public WaqtReplenishWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        try {
            WaqtAlarmScheduler.WaqtConfig config = WaqtAlarmScheduler.loadConfig(context);
            if (config.configured && !config.isAnyAlertActive()) {
                return Result.success();
            }

            if (config.configured) {
                tryRefreshMonthFromApi(context, config);
            }

            WaqtAlarmScheduler.checkAndReplenishAlarms(context);
            return Result.success();
        } catch (Exception e) {
            Log.w(TAG, "WaqtReplenishWorker encountered error; will retry", e);
            return Result.retry();
        }
    }

    public static void ensureScheduled(Context context) {
        if (context == null) return;
        try {
            PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                    WaqtReplenishWorker.class,
                    6,
                    TimeUnit.HOURS)
                    .build();

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
            );
        } catch (IllegalStateException e) {
            // Direct Boot before WorkManager initializes or test environment without WorkManager
            Log.d(TAG, "WorkManager not yet available in current context state: " + e.getMessage());
        } catch (Exception e) {
            Log.w(TAG, "Could not schedule WaqtReplenishWorker", e);
        }
    }

    private static void tryRefreshMonthFromApi(Context context, WaqtAlarmScheduler.WaqtConfig config) {
        long now = System.currentTimeMillis();
        TimeZone tz = WaqtAlarmScheduler.resolveTimeZone(config.timezoneId);
        Calendar cal = Calendar.getInstance(tz);
        cal.setTimeInMillis(now);

        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1;

        Map<String, List<WaqtAlarmScheduler.AlarmItem>> fetched = new HashMap<>();
        fetchMonthIntoMap(year, month, config, tz, fetched);

        // Also prefetch next month when within last 15 days of current month
        int daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        if (daysInMonth - cal.get(Calendar.DAY_OF_MONTH) < 16) {
            cal.add(Calendar.MONTH, 1);
            fetchMonthIntoMap(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, config, tz, fetched);
        }

        if (!fetched.isEmpty()) {
            WaqtAlarmScheduler.mergeAndSaveApiDays(context, fetched, now);
            Log.i(TAG, "Refreshed " + fetched.size() + " days of prayer times from backend in background.");
        }
    }

    private static void fetchMonthIntoMap(
            int year,
            int month,
            WaqtAlarmScheduler.WaqtConfig config,
            TimeZone tz,
            Map<String, List<WaqtAlarmScheduler.AlarmItem>> out) {
        HttpURLConnection conn = null;
        try {
            String urlStr = String.format(
                    Locale.US,
                    "%s?latitude=%.4f&longitude=%.4f&year=%d&month=%d&method=%d&school=%d",
                    API_CALENDAR_URL,
                    config.latitude,
                    config.longitude,
                    year,
                    month,
                    config.methodId,
                    config.school);

            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            if (conn.getResponseCode() != 200) {
                return;
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            reader.close();

            JSONObject root = new JSONObject(sb.toString());
            JSONArray days = root.optJSONArray("days");
            if (days == null) return;

            SimpleDateFormat time12EnFmt = new SimpleDateFormat("hh:mm a", Locale.US);
            time12EnFmt.setTimeZone(tz);

            for (int i = 0; i < days.length(); i++) {
                JSONObject dayObj = days.optJSONObject(i);
                if (dayObj == null) continue;
                String dateStr = dayObj.optString("date", "");
                if (dateStr.length() < 10) continue;

                int dYear = Integer.parseInt(dateStr.substring(0, 4));
                int dMonth = Integer.parseInt(dateStr.substring(5, 7));
                int dDay = Integer.parseInt(dateStr.substring(8, 10));

                JSONArray times = dayObj.optJSONArray("times");
                if (times == null) continue;

                List<WaqtAlarmScheduler.AlarmItem> items = new ArrayList<>();
                for (int j = 0; j < times.length(); j++) {
                    JSONObject t = times.optJSONObject(j);
                    if (t == null) continue;
                    String key = t.optString("key", "").toLowerCase(Locale.US);
                    boolean isPrayer = t.optBoolean("isPrayer", false) || "sunrise".equals(key);
                    if (!isPrayer) continue;

                    String atIso = t.optString("at", "");
                    long triggerMillis = parseIsoInstant(atIso);
                    if (triggerMillis <= 0L) continue;

                    String time24 = t.optString("time", "");
                    String time12En = formatFrom24h(time24, false);
                    String time12Bn = formatFrom24h(time24, true);

                    int id = WaqtAlarmScheduler.buildAlarmId(dYear, dMonth, dDay, key);
                    String title = WaqtAlarmScheduler.buildTitle(key, time12En, time12Bn, config.isBn);
                    String body = WaqtAlarmScheduler.buildBody(key, config.isBn);
                    items.add(new WaqtAlarmScheduler.AlarmItem(id, key, triggerMillis, title, body));
                }
                if (!items.isEmpty()) {
                    out.put(dateStr, items);
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "Offline or unreachable during background API refresh: " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static long parseIsoInstant(String iso) {
        if (iso == null || iso.isEmpty()) return -1L;
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                return java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli();
            }
        } catch (Exception ignored) {}
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
            return sdf.parse(iso).getTime();
        } catch (Exception ignored) {}
        return -1L;
    }

    private static String formatFrom24h(String time24, boolean isBn) {
        if (time24 == null || !time24.contains(":")) return time24 != null ? time24 : "";
        try {
            String[] parts = time24.trim().split(":");
            int h24 = Integer.parseInt(parts[0]);
            String m = parts[1].length() >= 2 ? parts[1].substring(0, 2) : parts[1];
            String period = h24 >= 12 ? "PM" : "AM";
            int h12 = h24 % 12;
            if (h12 == 0) h12 = 12;
            String res = String.format(Locale.US, "%02d:%s %s", h12, m, period);
            if (!isBn) return res;
            char[] bnDigits = new char[]{'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
            StringBuilder sb = new StringBuilder(res.length());
            for (int i = 0; i < res.length(); i++) {
                char ch = res.charAt(i);
                if (ch >= '0' && ch <= '9') sb.append(bnDigits[ch - '0']);
                else sb.append(ch);
            }
            return sb.toString();
        } catch (Exception e) {
            return time24;
        }
    }
}
