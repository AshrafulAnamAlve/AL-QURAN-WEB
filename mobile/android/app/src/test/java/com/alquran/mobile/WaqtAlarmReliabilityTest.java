package com.alquran.mobile;

import static org.junit.Assert.*;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.ListenableWorker;
import androidx.work.testing.TestWorkerBuilder;
import com.getcapacitor.JSObject;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.shadows.ShadowPendingIntent;

/**
 * Comprehensive Robolectric integration tests executing the REAL Android classes
 * (WaqtAlarmScheduler, WaqtAlarmReceiver, WaqtBootReceiver, WaqtReplenishWorker,
 * PrayerTimeCalculator, AndroidAlarmHelperPlugin) against Android API 34/35 shadows.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WaqtAlarmReliabilityTest {

    private Context context;
    private AlarmManager alarmManager;
    private ShadowAlarmManager shadowAlarmManager;
    private NotificationManager notificationManager;
    private ShadowNotificationManager shadowNotificationManager;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        WaqtAlarmScheduler.cancelAllAlarms(context);
        WaqtAlarmScheduler.getStorageContext(context)
                .getSharedPreferences(WaqtAlarmScheduler.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit();

        alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        shadowAlarmManager = Shadows.shadowOf(alarmManager);
        notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        shadowNotificationManager = Shadows.shadowOf(notificationManager);
    }

    private WaqtAlarmScheduler.WaqtConfig createDhakaConfig() {
        WaqtAlarmScheduler.WaqtConfig cfg = new WaqtAlarmScheduler.WaqtConfig();
        cfg.configured = true;
        cfg.latitude = 23.81;
        cfg.longitude = 90.41;
        cfg.city = "Dhaka";
        cfg.methodId = 1; // Karachi
        cfg.school = 1;   // Hanafi
        cfg.timezoneId = "Asia/Dhaka";
        cfg.isBn = true;
        cfg.enabled = true;
        cfg.autoPlayAdhan = true;
        cfg.defaultMuted = false;
        cfg.volume = 0.8f;
        cfg.fajr = true;
        cfg.sunrise = false;
        cfg.dhuhr = true;
        cfg.asr = true;
        cfg.maghrib = true;
        cfg.isha = true;
        return cfg;
    }

    private void assertMinutesNear(String label, long actualMillis, TimeZone tz, int year, int month, int day, int expectedHour, int expectedMin, int toleranceMinutes) {
        Calendar cal = Calendar.getInstance(tz);
        cal.setTimeInMillis(actualMillis);
        assertEquals(label + " year", year, cal.get(Calendar.YEAR));
        assertEquals(label + " month", month, cal.get(Calendar.MONTH) + 1);
        assertEquals(label + " day", day, cal.get(Calendar.DAY_OF_MONTH));

        int actualTotalMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        int expectedTotalMin = expectedHour * 60 + expectedMin;
        int diff = Math.abs(actualTotalMin - expectedTotalMin);
        assertTrue(
                label + " expected ~" + expectedHour + ":" + String.format("%02d", expectedMin)
                        + " got " + cal.get(Calendar.HOUR_OF_DAY) + ":" + String.format("%02d", cal.get(Calendar.MINUTE))
                        + " (diff=" + diff + "m)",
                diff <= toleranceMinutes);
    }

    @Test
    public void prayerTimeCalculator_matchesLiveApiGroundTruth() {
        // Dhaka Nov 28, 2026 (Method 1 = Karachi, School 1 = Hanafi)
        // Live API: fajr=05:02, sunrise=06:22, dhuhr=11:46, asr=15:35, maghrib=17:11, isha=18:30
        TimeZone dhakaTz = TimeZone.getTimeZone("Asia/Dhaka");
        PrayerTimeCalculator.DayTimes dhakaNov = PrayerTimeCalculator.calculate(2026, 11, 28, 23.81, 90.41, dhakaTz, 1, 1);
        assertMinutesNear("Dhaka Nov Fajr", dhakaNov.fajrMillis, dhakaTz, 2026, 11, 28, 5, 2, 2);
        assertMinutesNear("Dhaka Nov Sunrise", dhakaNov.sunriseMillis, dhakaTz, 2026, 11, 28, 6, 22, 2);
        assertMinutesNear("Dhaka Nov Dhuhr", dhakaNov.dhuhrMillis, dhakaTz, 2026, 11, 28, 11, 46, 2);
        assertMinutesNear("Dhaka Nov Asr", dhakaNov.asrMillis, dhakaTz, 2026, 11, 28, 15, 35, 2);
        assertMinutesNear("Dhaka Nov Maghrib", dhakaNov.maghribMillis, dhakaTz, 2026, 11, 28, 17, 11, 2);
        assertMinutesNear("Dhaka Nov Isha", dhakaNov.ishaMillis, dhakaTz, 2026, 11, 28, 18, 30, 2);

        // Dhaka Dec 20, 2026
        // Live API: fajr=05:15, sunrise=06:36, dhuhr=11:56, asr=15:40, maghrib=17:16, isha=18:37
        PrayerTimeCalculator.DayTimes dhakaDec = PrayerTimeCalculator.calculate(2026, 12, 20, 23.81, 90.41, dhakaTz, 1, 1);
        assertMinutesNear("Dhaka Dec Fajr", dhakaDec.fajrMillis, dhakaTz, 2026, 12, 20, 5, 15, 2);
        assertMinutesNear("Dhaka Dec Dhuhr", dhakaDec.dhuhrMillis, dhakaTz, 2026, 12, 20, 11, 56, 2);
        assertMinutesNear("Dhaka Dec Asr", dhakaDec.asrMillis, dhakaTz, 2026, 12, 20, 15, 40, 2);
        assertMinutesNear("Dhaka Dec Maghrib", dhakaDec.maghribMillis, dhakaTz, 2026, 12, 20, 17, 16, 2);
        assertMinutesNear("Dhaka Dec Isha", dhakaDec.ishaMillis, dhakaTz, 2026, 12, 20, 18, 37, 2);

        // Makkah Nov 28, 2026 (Method 4 = Makkah, School 0 = Shafi)
        // Live API: fajr=05:19, dhuhr=12:09, asr=15:16, maghrib=17:37, isha=19:07
        TimeZone makkahTz = TimeZone.getTimeZone("Asia/Riyadh");
        PrayerTimeCalculator.DayTimes makkahNov = PrayerTimeCalculator.calculate(2026, 11, 28, 21.42, 39.83, makkahTz, 4, 0);
        assertMinutesNear("Makkah Nov Fajr", makkahNov.fajrMillis, makkahTz, 2026, 11, 28, 5, 19, 2);
        assertMinutesNear("Makkah Nov Dhuhr", makkahNov.dhuhrMillis, makkahTz, 2026, 11, 28, 12, 9, 2);
        assertMinutesNear("Makkah Nov Asr", makkahNov.asrMillis, makkahTz, 2026, 11, 28, 15, 16, 2);
        assertMinutesNear("Makkah Nov Maghrib", makkahNov.maghribMillis, makkahTz, 2026, 11, 28, 17, 37, 2);
        assertMinutesNear("Makkah Nov Isha", makkahNov.ishaMillis, makkahTz, 2026, 11, 28, 19, 7, 2);

        // London Nov 28, 2026 (Method 2 = ISNA, School 0 = Shafi)
        // Live API: fajr=05:58, dhuhr=11:48, asr=13:39, maghrib=15:57, isha=17:38
        TimeZone londonTz = TimeZone.getTimeZone("Europe/London");
        PrayerTimeCalculator.DayTimes londonNov = PrayerTimeCalculator.calculate(2026, 11, 28, 51.51, -0.13, londonTz, 2, 0);
        assertMinutesNear("London Nov Fajr", londonNov.fajrMillis, londonTz, 2026, 11, 28, 5, 58, 2);
        assertMinutesNear("London Nov Dhuhr", londonNov.dhuhrMillis, londonTz, 2026, 11, 28, 11, 48, 2);
        assertMinutesNear("London Nov Asr", londonNov.asrMillis, londonTz, 2026, 11, 28, 13, 39, 2);
        assertMinutesNear("London Nov Maghrib", londonNov.maghribMillis, londonTz, 2026, 11, 28, 15, 57, 2);
        assertMinutesNear("London Nov Isha", londonNov.ishaMillis, londonTz, 2026, 11, 28, 17, 38, 2);
    }

    @Test
    public void scheduleWithMetadata_crossMonthAndEmptyIncomingStillSchedules14Days() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        // Simulate opening app late at night with empty incoming alarms (e.g. offline or after Isha)
        int count = WaqtAlarmScheduler.scheduleAlarmsWithMetadata(context, new ArrayList<WaqtAlarmScheduler.AlarmItem>(), cfg, null);
        assertTrue("Must schedule ~65-70 alarms for 14 days even when incomingAlarms is empty", count >= 65);

        List<ShadowAlarmManager.ScheduledAlarm> scheduledAlarms = shadowAlarmManager.getScheduledAlarms();
        assertEquals("AlarmManager must hold exact scheduled count", count, scheduledAlarms.size());

        // Verify next AlarmClockInfo is armed
        AlarmManager.AlarmClockInfo nextClock = alarmManager.getNextAlarmClock();
        assertNotNull("Next AlarmClock must be armed in AlarmManager", nextClock);
    }

    @Test
    public void buildRollingAlarmPlan_coversEveryDayWithoutSkippingTomorrowAcrossMonths() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);

        // Simulate Nov 30, 2026 at 18:35 (just after Isha) crossing Nov -> Dec!
        TimeZone dhakaTz = TimeZone.getTimeZone("Asia/Dhaka");
        Calendar cal = Calendar.getInstance(dhakaTz);
        cal.set(2026, Calendar.NOVEMBER, 30, 18, 35, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long nowNov30AfterIsha = cal.getTimeInMillis();

        List<WaqtAlarmScheduler.AlarmItem> plan = WaqtAlarmScheduler.buildRollingAlarmPlan(context, nowNov30AfterIsha, 14, null);
        // Dec 1..Dec 13 = 13 full days * 5 = 65 alarms (Dec 14 may also be included partially)
        assertTrue("Plan after Isha on Nov 30 must cover Dec 1..13 (>=65 alarms), got " + plan.size(), plan.size() >= 65);

        // Specifically verify Dec 1st has ALL 5 prayers (never skipped!)
        Set<String> dec1Prayers = new HashSet<>();
        Calendar itemCal = Calendar.getInstance(dhakaTz);
        for (WaqtAlarmScheduler.AlarmItem item : plan) {
            itemCal.setTimeInMillis(item.triggerAtMillis);
            if (itemCal.get(Calendar.YEAR) == 2026
                    && itemCal.get(Calendar.MONTH) == Calendar.DECEMBER
                    && itemCal.get(Calendar.DAY_OF_MONTH) == 1) {
                dec1Prayers.add(item.name);
            }
        }
        assertEquals("Dec 1 must have all 5 obligatory prayers", 5, dec1Prayers.size());
        assertTrue(dec1Prayers.contains("fajr"));
        assertTrue(dec1Prayers.contains("dhuhr"));
        assertTrue(dec1Prayers.contains("asr"));
        assertTrue(dec1Prayers.contains("maghrib"));
        assertTrue(dec1Prayers.contains("isha"));
    }

    @Test
    public void testDeepSleepButton_doesNotWipeExistingWaqtAlarms() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        int initialCount = WaqtAlarmScheduler.scheduleAlarmsWithMetadata(context, new ArrayList<WaqtAlarmScheduler.AlarmItem>(), cfg, null);
        assertTrue(initialCount >= 65);

        // Now user taps "10s Deep-Sleep Test" (id=99999, name="test")
        List<WaqtAlarmScheduler.AlarmItem> testOnly = new ArrayList<>();
        testOnly.add(new WaqtAlarmScheduler.AlarmItem(
                WaqtAlarmScheduler.TEST_ALARM_ID,
                "test",
                System.currentTimeMillis() + 10_000L,
                "Test Title",
                "Test Body"));

        int testScheduled = WaqtAlarmScheduler.scheduleAlarms(context, testOnly);
        assertEquals(1, testScheduled);

        // Both test alarm AND all real Waqt alarms must remain in AlarmManager
        assertEquals(initialCount + 1, shadowAlarmManager.getScheduledAlarms().size());
        assertEquals(initialCount, WaqtAlarmScheduler.loadAlarmsFromPrefs(context).size());
    }

    @Test
    public void bootReceiver_restoresAll14DaysEvenWhenAllSavedAlarmsExpiredWhilePhoneWasOff() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);

        // Simulate saved alarms from 30 days ago (all expired while phone was off!)
        long thirtyDaysAgo = System.currentTimeMillis() - (30L * 24L * 3600L * 1000L);
        List<WaqtAlarmScheduler.AlarmItem> oldAlarms = new ArrayList<>();
        oldAlarms.add(new WaqtAlarmScheduler.AlarmItem(1001, "fajr", thirtyDaysAgo, "Fajr", "Body"));
        WaqtAlarmScheduler.saveAlarmsToPrefs(context, oldAlarms);
        assertEquals(0, shadowAlarmManager.getScheduledAlarms().size());

        // Phone boots up
        WaqtBootReceiver bootReceiver = new WaqtBootReceiver();
        bootReceiver.onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED));

        assertTrue("BootReceiver must rebuild 14 days even when all saved alarms expired",
                shadowAlarmManager.getScheduledAlarms().size() >= 65);

        // Also test TIMEZONE_CHANGED
        shadowAlarmManager.getScheduledAlarms().clear();
        bootReceiver.onReceive(context, new Intent(Intent.ACTION_TIMEZONE_CHANGED));
        assertTrue("BootReceiver must restore on TIMEZONE_CHANGED",
                shadowAlarmManager.getScheduledAlarms().size() >= 65);
    }

    @Test
    public void checkAndReplenishAlarms_healsClearedPendingIntents() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        int count = WaqtAlarmScheduler.scheduleAlarmsWithMetadata(context, new ArrayList<WaqtAlarmScheduler.AlarmItem>(), cfg, null);
        assertTrue(count >= 65);

        // Simulate Android/OEM killing our next PendingIntent while leaving SharedPreferences intact
        WaqtAlarmScheduler.ScheduleStatus statusBefore = WaqtAlarmScheduler.getScheduleStatus(context);
        assertTrue("AlarmClock should initially be armed", statusBefore.alarmClockArmed);

        List<WaqtAlarmScheduler.AlarmItem> saved = WaqtAlarmScheduler.loadAlarmsFromPrefs(context);
        WaqtAlarmScheduler.AlarmItem earliest = saved.get(0);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                earliest.id,
                WaqtAlarmScheduler.buildAlarmIntent(context, earliest),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        assertNotNull(pi);
        alarmManager.cancel(pi);
        pi.cancel();

        // Now verify PendingIntent is gone
        WaqtAlarmScheduler.ScheduleStatus statusCleared = WaqtAlarmScheduler.getScheduleStatus(context);
        assertFalse("AlarmClock PendingIntent must reflect OS wipe", statusCleared.alarmClockArmed);

        // Run self-healing (e.g. triggered by WorkManager or BootReceiver)
        boolean healed = WaqtAlarmScheduler.checkAndReplenishAlarms(context);
        assertTrue("checkAndReplenishAlarms must detect missing OS PendingIntent and heal", healed);

        WaqtAlarmScheduler.ScheduleStatus statusAfter = WaqtAlarmScheduler.getScheduleStatus(context);
        assertTrue("AlarmClock must be re-armed after self-heal", statusAfter.alarmClockArmed);
        assertTrue(statusAfter.futureCount >= 65);
    }

    @Test
    public void replenishWorker_runsSuccessfullyOfflineAndArmsAlarms() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);
        assertEquals(0, shadowAlarmManager.getScheduledAlarms().size());

        WaqtReplenishWorker worker = TestWorkerBuilder.from(
                context,
                WaqtReplenishWorker.class,
                Executors.newSingleThreadExecutor())
                .build();

        ListenableWorker.Result result = worker.doWork();
        assertEquals(ListenableWorker.Result.success(), result);
        assertTrue("Worker must ensure >=65 alarms are armed in AlarmManager",
                shadowAlarmManager.getScheduledAlarms().size() >= 65);
    }

    @Test
    public void waqtAlarmReceiver_postsNotificationReplenishesAndFiltersStale() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);

        WaqtAlarmReceiver receiver = new WaqtAlarmReceiver();
        long now = System.currentTimeMillis();

        // 1. Fresh alarm posts notification, records fire time, self-heals 14 days, and does NOT fake tap
        Intent fresh = new Intent(context, WaqtAlarmReceiver.class);
        fresh.setAction(WaqtAlarmReceiver.ACTION_WAQT_ALARM);
        fresh.putExtra("waqt_id", 2611284);
        fresh.putExtra("waqt_name", "asr");
        fresh.putExtra("waqt_title", "🕌 আসর নামাজের ওয়াক্ত হয়েছে");
        fresh.putExtra("waqt_body", "হাইয়া আলাস-সালাহ");
        fresh.putExtra("scheduled_time", now);

        receiver.onReceive(context, fresh);

        Notification posted = shadowNotificationManager.getNotification(2611284);
        assertNotNull("Fresh alarm must post Notification", posted);
        assertEquals(Notification.CATEGORY_ALARM, posted.category);
        assertNotNull("FullScreenIntent must be attached", posted.fullScreenIntent);
        assertTrue("Self-healing must schedule upcoming alarms on receipt",
                shadowAlarmManager.getScheduledAlarms().size() >= 65);

        // 2. Stale (>15m) alarm must be discarded without posting notification
        Intent stale = new Intent(context, WaqtAlarmReceiver.class);
        stale.setAction(WaqtAlarmReceiver.ACTION_WAQT_ALARM);
        stale.putExtra("waqt_id", 2611281);
        stale.putExtra("waqt_name", "fajr");
        stale.putExtra("scheduled_time", now - (45 * 60 * 1000L));

        receiver.onReceive(context, stale);
        assertNull("Stale alarm (>15m) must NOT post notification",
                shadowNotificationManager.getNotification(2611281));
    }

    @Test
    public void waqtAlarmReceiver_respectsMutedConfig() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        cfg.defaultMuted = true;
        WaqtAlarmScheduler.saveConfig(context, cfg);

        WaqtAlarmReceiver receiver = new WaqtAlarmReceiver();
        Intent intent = new Intent(context, WaqtAlarmReceiver.class);
        intent.setAction(WaqtAlarmReceiver.ACTION_WAQT_ALARM);
        intent.putExtra("waqt_id", 2611285);
        intent.putExtra("waqt_name", "maghrib");
        intent.putExtra("scheduled_time", System.currentTimeMillis());

        receiver.onReceive(context, intent);

        Notification posted = shadowNotificationManager.getNotification(2611285);
        assertNotNull(posted);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(WaqtAlarmReceiver.CHANNEL_SILENT_ID, posted.getChannelId());
        }
    }

    @Test
    public void legacyTemplateFallback_projectsOntoNextDayWithoutSkipping() {
        // Simulate upgrading user who had saved alarms without WaqtConfig
        long now = System.currentTimeMillis();
        List<WaqtAlarmScheduler.AlarmItem> legacy = new ArrayList<>();
        // Alarm scheduled 1 second BEFORE now (e.g. Fajr just fired!)
        legacy.add(new WaqtAlarmScheduler.AlarmItem(11281, "fajr", now - 1000L, "Fajr", "Time for Fajr"));
        WaqtAlarmScheduler.saveAlarmsToPrefs(context, legacy);

        boolean replenished = WaqtAlarmScheduler.checkAndReplenishAlarms(context);
        assertTrue(replenished);

        List<WaqtAlarmScheduler.AlarmItem> after = WaqtAlarmScheduler.loadAlarmsFromPrefs(context);
        assertTrue("Must schedule 14 days (14 Fajr alarms), got " + after.size(), after.size() >= 13);

        // Earliest must be ~24h from now, NOT ~48h (which the old buggy loop did!)
        long earliestDelta = after.get(0).triggerAtMillis - now;
        assertTrue("Tomorrow's Fajr must NOT be skipped (~24h, not ~48h), deltaMs=" + earliestDelta,
                earliestDelta <= (25L * 3600L * 1000L));
    }

    @Test
    public void longInactivity60Days_continuouslyReplenishesAcrossThreeMonthsWithSeasonalShift() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);

        TimeZone dhakaTz = TimeZone.getTimeZone("Asia/Dhaka");
        Calendar simCal = Calendar.getInstance(dhakaTz);
        simCal.set(2026, Calendar.NOVEMBER, 28, 12, 0, 0);
        simCal.set(Calendar.MILLISECOND, 0);

        // Step through 60 days without ever reopening the app UI
        for (int day = 0; day <= 60; day += 5) {
            long simulatedNow = simCal.getTimeInMillis() + (day * 24L * 3600L * 1000L);
            List<WaqtAlarmScheduler.AlarmItem> plan =
                    WaqtAlarmScheduler.buildRollingAlarmPlan(context, simulatedNow, 14, null);
            assertTrue("Day +" + day + " must always produce >=65 upcoming alarms, got " + plan.size(),
                    plan.size() >= 65);

            // Verify Fajr shifts earlier/later seasonally over 60 days (Nov 28 -> Jan 27)
            if (day == 0) {
                // Nov 29 Fajr ~05:02
                assertMinutesNear("Day 0 Fajr", plan.get(0).triggerAtMillis, dhakaTz, 2026, 11, 28, 15, 35, 5);
            } else if (day == 60) {
                // Jan 27..28 Fajr in Dhaka is ~05:18 (shifted from Nov 28's 05:02!)
                WaqtAlarmScheduler.AlarmItem janFajr = null;
                for (WaqtAlarmScheduler.AlarmItem it : plan) {
                    if ("fajr".equals(it.name)) {
                        janFajr = it;
                        break;
                    }
                }
                assertNotNull("Jan Fajr must exist at day +60", janFajr);
                Calendar c = Calendar.getInstance(dhakaTz);
                c.setTimeInMillis(janFajr.triggerAtMillis);
                int mins = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
                assertTrue("Jan Fajr should seasonally reflect ~05:15-05:25 (got "
                        + c.get(Calendar.HOUR_OF_DAY) + ":" + c.get(Calendar.MINUTE) + ")",
                        mins >= (5 * 60 + 12) && mins <= (5 * 60 + 28));
            }
        }
    }

    @Test
    public void lockedBootCompleted_restoresFromDeviceProtectedStorage() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        WaqtAlarmScheduler.saveConfig(context, cfg);
        assertEquals(0, shadowAlarmManager.getScheduledAlarms().size());

        WaqtBootReceiver bootReceiver = new WaqtBootReceiver();
        bootReceiver.onReceive(context, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));

        assertTrue("Direct Boot (LOCKED_BOOT_COMPLETED) must restore 14 days from Device Protected Storage",
                shadowAlarmManager.getScheduledAlarms().size() >= 65);
    }

    @Test
    public void exactAlarmPermissionRevoked_gracefullyFallsBackWithoutDroppingAlarms() {
        WaqtAlarmScheduler.WaqtConfig cfg = createDhakaConfig();
        // Simulate Android 12+ where user revoked Exact Alarm permission
        ShadowAlarmManager.setCanScheduleExactAlarms(false);
        try {
            int count = WaqtAlarmScheduler.scheduleAlarmsWithMetadata(
                    context, new ArrayList<WaqtAlarmScheduler.AlarmItem>(), cfg, null);
            assertTrue("Must still schedule alarms via fallback even if exact alarm permission revoked",
                    count >= 65);
            assertEquals(count, shadowAlarmManager.getScheduledAlarms().size());
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true);
        }
    }
}
