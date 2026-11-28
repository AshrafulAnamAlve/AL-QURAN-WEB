package com.alquran.mobile;

import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TimeZone;

/**
 * Pure on-device astronomical prayer time calculator (PrayTimes / Jean Meeus algorithm).
 *
 * Ensures accurate prayer times indefinitely offline without drifting when the app is not
 * opened for weeks, months, or years, and supports all Aladhan calculation methods and
 * Shafi/Hanafi Asr schools.
 */
public final class PrayerTimeCalculator {
    private static final int NUM_ITERATIONS = 2;

    private PrayerTimeCalculator() {}

    public static final class DayTimes {
        public final long fajrMillis;
        public final long sunriseMillis;
        public final long dhuhrMillis;
        public final long asrMillis;
        public final long maghribMillis;
        public final long ishaMillis;

        public DayTimes(
                long fajrMillis,
                long sunriseMillis,
                long dhuhrMillis,
                long asrMillis,
                long maghribMillis,
                long ishaMillis) {
            this.fajrMillis = fajrMillis;
            this.sunriseMillis = sunriseMillis;
            this.dhuhrMillis = dhuhrMillis;
            this.asrMillis = asrMillis;
            this.maghribMillis = maghribMillis;
            this.ishaMillis = ishaMillis;
        }

        public Map<String, Long> asOrderedMap() {
            Map<String, Long> map = new LinkedHashMap<>();
            map.put("fajr", fajrMillis);
            map.put("sunrise", sunriseMillis);
            map.put("dhuhr", dhuhrMillis);
            map.put("asr", asrMillis);
            map.put("maghrib", maghribMillis);
            map.put("isha", ishaMillis);
            return map;
        }
    }

    private static final class MethodParams {
        final double fajrAngle;
        final double maghribValue;
        final boolean maghribIsMinutes;
        final double ishaValue;
        final boolean ishaIsMinutes;

        MethodParams(
                double fajrAngle,
                double maghribValue,
                boolean maghribIsMinutes,
                double ishaValue,
                boolean ishaIsMinutes) {
            this.fajrAngle = fajrAngle;
            this.maghribValue = maghribValue;
            this.maghribIsMinutes = maghribIsMinutes;
            this.ishaValue = ishaValue;
            this.ishaIsMinutes = ishaIsMinutes;
        }
    }

    private static MethodParams getMethodParams(int methodId) {
        switch (methodId) {
            case 2:  // ISNA
                return new MethodParams(15.0, 0.0, true, 15.0, false);
            case 3:  // MWL
                return new MethodParams(18.0, 0.0, true, 17.0, false);
            case 4:  // Makkah (Umm Al-Qura)
                return new MethodParams(18.5, 0.0, true, 90.0, true);
            case 5:  // Egypt
                return new MethodParams(19.5, 0.0, true, 17.5, false);
            case 7:  // Tehran
                return new MethodParams(17.7, 4.5, false, 14.0, false);
            case 8:  // Gulf
                return new MethodParams(19.5, 0.0, true, 90.0, true);
            case 9:  // Kuwait
                return new MethodParams(18.0, 0.0, true, 17.5, false);
            case 10: // Qatar
                return new MethodParams(18.0, 0.0, true, 90.0, true);
            case 11: // Singapore
            case 17: // JAKIM
            case 20: // Kemenag
                return new MethodParams(20.0, 0.0, true, 18.0, false);
            case 12: // France
                return new MethodParams(12.0, 0.0, true, 12.0, false);
            case 13: // Diyanet Turkey
            case 19: // Algeria
                return new MethodParams(18.0, 0.0, true, 17.0, false);
            case 14: // Russia
                return new MethodParams(16.0, 0.0, true, 15.0, false);
            case 16: // Dubai
                return new MethodParams(18.2, 0.0, true, 18.2, false);
            case 21: // Morocco
                return new MethodParams(19.0, 0.0, true, 17.0, false);
            case 22: // Portugal
                return new MethodParams(18.0, 3.0, true, 77.0, true);
            case 23: // Jordan
                return new MethodParams(18.0, 5.0, true, 18.0, false);
            case 1:  // Karachi (default for Bangladesh / South Asia)
            case 15: // Moonsighting
            case 18: // Tunisia
            default:
                return new MethodParams(18.0, 0.0, true, 18.0, false);
        }
    }

    /**
     * Computes prayer instants (UTC epoch millis) for the given local date and location.
     *
     * @param year       Gregorian year
     * @param month      1-12
     * @param day        1-31
     * @param latitude   degrees (-90..90)
     * @param longitude  degrees (-180..180)
     * @param timeZone   target timezone
     * @param methodId   Aladhan method ID (1=Karachi, 2=ISNA, etc.)
     * @param school     0=Shafi/Standard, 1=Hanafi
     */
    public static DayTimes calculate(
            int year,
            int month,
            int day,
            double latitude,
            double longitude,
            TimeZone timeZone,
            int methodId,
            int school) {

        double clampedLat = Math.max(-65.0, Math.min(65.0, latitude));
        MethodParams params = getMethodParams(methodId);
        int asrFactor = (school == 0) ? 1 : 2;

        Calendar cal = Calendar.getInstance(timeZone);
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month - 1);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long localMidnightMillis = cal.getTimeInMillis();

        // Compute UTC offset at noon local time to handle DST transition days cleanly
        double tzOffsetHours = timeZone.getOffset(localMidnightMillis + 12L * 3600L * 1000L) / 3600000.0;

        double jd = julianDate(year, month, day) - longitude / (15.0 * 24.0);

        // Initial day fraction guesses
        double fajr = 5.0 / 24.0;
        double sunrise = 6.0 / 24.0;
        double dhuhr = 12.0 / 24.0;
        double asr = 13.0 / 24.0;
        double sunset = 18.0 / 24.0;
        double isha = 18.0 / 24.0;

        double riseSetAngle = 0.833;

        for (int i = 0; i < NUM_ITERATIONS; i++) {
            fajr = sunAngleTime(jd, clampedLat, params.fajrAngle, fajr, true) / 24.0;
            sunrise = sunAngleTime(jd, clampedLat, riseSetAngle, sunrise, true) / 24.0;
            dhuhr = midDay(jd, dhuhr) / 24.0;
            asr = asrTime(jd, clampedLat, asrFactor, asr) / 24.0;
            sunset = sunAngleTime(jd, clampedLat, riseSetAngle, sunset, false) / 24.0;
            if (!params.ishaIsMinutes) {
                isha = sunAngleTime(jd, clampedLat, params.ishaValue, isha, false) / 24.0;
            }
        }

        double fajrH = fajr * 24.0;
        double sunriseH = sunrise * 24.0;
        double dhuhrH = dhuhr * 24.0;
        double asrH = asr * 24.0;
        double sunsetH = sunset * 24.0;
        double maghribH = params.maghribIsMinutes
                ? sunsetH + params.maghribValue / 60.0
                : sunAngleTime(jd, clampedLat, params.maghribValue, sunset, false);
        double ishaH = params.ishaIsMinutes
                ? maghribH + params.ishaValue / 60.0
                : isha * 24.0;

        // High-latitude fallback if Fajr or Isha didn't resolve (NaN)
        double nightHours = fixHour(sunriseH - sunsetH);
        if (Double.isNaN(fajrH)) {
            fajrH = sunriseH - (nightHours / 7.0);
        }
        if (Double.isNaN(ishaH)) {
            ishaH = sunsetH + (nightHours / 7.0);
        }

        double shift = tzOffsetHours - longitude / 15.0;

        return new DayTimes(
                toEpochMillis(localMidnightMillis, fajrH + shift),
                toEpochMillis(localMidnightMillis, sunriseH + shift),
                toEpochMillis(localMidnightMillis, dhuhrH + shift),
                toEpochMillis(localMidnightMillis, asrH + shift),
                toEpochMillis(localMidnightMillis, maghribH + shift),
                toEpochMillis(localMidnightMillis, ishaH + shift));
    }

    private static long toEpochMillis(long localMidnightMillis, double localHours) {
        double normalized = fixHour(localHours);
        long minutes = Math.round(normalized * 60.0);
        return localMidnightMillis + (minutes * 60000L);
    }

    private static double julianDate(int year, int month, int day) {
        int y = year;
        int m = month;
        if (m <= 2) {
            y -= 1;
            m += 12;
        }
        double a = Math.floor(y / 100.0);
        double b = 2.0 - a + Math.floor(a / 4.0);
        return Math.floor(365.25 * (y + 4716))
                + Math.floor(30.6001 * (m + 1))
                + day
                + b
                - 1524.5;
    }

    private static double[] sunPosition(double jd) {
        double d = jd - 2451545.0;
        double g = fixAngle(357.529 + 0.98560028 * d);
        double q = fixAngle(280.459 + 0.98564736 * d);
        double l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2.0 * g));
        double e = 23.439 - 0.00000036 * d;

        double ra = darctan2(dcos(e) * dsin(l), dcos(l)) / 15.0;
        double eqt = q / 15.0 - fixHour(ra);
        double decl = darcsin(dsin(e) * dsin(l));
        return new double[]{decl, eqt};
    }

    private static double midDay(double jd, double t) {
        double eqt = sunPosition(jd + t)[1];
        return fixHour(12.0 - eqt);
    }

    private static double sunAngleTime(double jd, double lat, double angle, double t, boolean ccw) {
        double decl = sunPosition(jd + t)[0];
        double noon = midDay(jd, t);
        double cosH = (-dsin(angle) - dsin(decl) * dsin(lat)) / (dcos(decl) * dcos(lat));
        if (cosH < -1.0 || cosH > 1.0) {
            return Double.NaN;
        }
        double deltaHours = (1.0 / 15.0) * darccos(cosH);
        return noon + (ccw ? -deltaHours : deltaHours);
    }

    private static double asrTime(double jd, double lat, int factor, double t) {
        double decl = sunPosition(jd + t)[0];
        double angle = -darccot(factor + dtan(Math.abs(lat - decl)));
        return sunAngleTime(jd, lat, angle, t, false);
    }

    private static double dsin(double d) {
        return Math.sin(Math.toRadians(d));
    }

    private static double dcos(double d) {
        return Math.cos(Math.toRadians(d));
    }

    private static double dtan(double d) {
        return Math.tan(Math.toRadians(d));
    }

    private static double darcsin(double x) {
        return Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, x))));
    }

    private static double darccos(double x) {
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, x))));
    }

    private static double darctan2(double y, double x) {
        return Math.toDegrees(Math.atan2(y, x));
    }

    private static double darccot(double x) {
        return Math.toDegrees(Math.atan(1.0 / x));
    }

    private static double fixAngle(double a) {
        double r = a - 360.0 * Math.floor(a / 360.0);
        return r < 0 ? r + 360.0 : r;
    }

    private static double fixHour(double h) {
        double r = h - 24.0 * Math.floor(h / 24.0);
        return r < 0 ? r + 24.0 : r;
    }
}
