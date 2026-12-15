/*
 * Sun Path - a sun path viewer for Android.
 * Copyright (C) 2026 Mike Howell
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.solutions418.sunpath;

import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Sun position from the NOAA solar calculator equations (after Meeus,
 * "Astronomical Algorithms"). Accurate to well under 0.1 degree for
 * years 1900-2100, which is far better than a phone compass.
 *
 * Azimuth is in degrees clockwise from true north, altitude in degrees
 * above the horizon.
 */
public final class SolarCalc {

    /** Altitude of the sun's centre at sunrise/sunset (refraction + semi-diameter). */
    public static final double RISE_SET_ALTITUDE = -0.833;

    private SolarCalc() {}

    /** Result of {@link #position}: {azimuth, altitude, declination}. */
    public static double[] position(long epochMillis, double latDeg, double lonDeg, boolean refraction) {
        double jd = epochMillis / 86400000.0 + 2440587.5;
        double t = (jd - 2451545.0) / 36525.0;

        double l0 = mod360(280.46646 + t * (36000.76983 + t * 0.0003032));
        double m = 357.52911 + t * (35999.05029 - 0.0001537 * t);
        double e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
        double mr = Math.toRadians(m);
        double c = Math.sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t))
                + Math.sin(2 * mr) * (0.019993 - 0.000101 * t)
                + Math.sin(3 * mr) * 0.000289;
        double trueLong = l0 + c;
        double omega = Math.toRadians(125.04 - 1934.136 * t);
        double lambda = Math.toRadians(trueLong - 0.00569 - 0.00478 * Math.sin(omega));
        double eps0 = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60;
        double eps = Math.toRadians(eps0 + 0.00256 * Math.cos(omega));
        double decl = Math.asin(Math.sin(eps) * Math.sin(lambda));

        double y = Math.tan(eps / 2);
        y *= y;
        double l0r = Math.toRadians(l0);
        double eqTime = 4 * Math.toDegrees(y * Math.sin(2 * l0r)
                - 2 * e * Math.sin(mr)
                + 4 * e * y * Math.sin(mr) * Math.cos(2 * l0r)
                - 0.5 * y * y * Math.sin(4 * l0r)
                - 1.25 * e * e * Math.sin(2 * mr)); // minutes

        double minutesUtc = Math.floorMod(epochMillis, 86400000L) / 60000.0;
        double trueSolarMin = minutesUtc + eqTime + 4 * lonDeg;
        double hourAngle = Math.toRadians(trueSolarMin / 4 - 180);

        double lat = Math.toRadians(latDeg);
        double cosZen = Math.sin(lat) * Math.sin(decl) + Math.cos(lat) * Math.cos(decl) * Math.cos(hourAngle);
        cosZen = Math.max(-1, Math.min(1, cosZen));
        double alt = 90 - Math.toDegrees(Math.acos(cosZen));
        double az = Math.toDegrees(Math.atan2(Math.sin(hourAngle),
                Math.cos(hourAngle) * Math.sin(lat) - Math.tan(decl) * Math.cos(lat))) + 180;
        if (refraction) alt += refraction(alt);
        return new double[]{mod360(az), alt, Math.toDegrees(decl)};
    }

    /** Atmospheric refraction in degrees for an apparent geometric altitude (NOAA approximation). */
    public static double refraction(double alt) {
        if (alt > 85) return 0;
        double te = Math.tan(Math.toRadians(alt));
        double r;
        if (alt > 5) r = 58.1 / te - 0.07 / (te * te * te) + 0.000086 / Math.pow(te, 5);
        else if (alt > -0.575) r = 1735 + alt * (-518.2 + alt * (103.4 + alt * (-12.79 + alt * 0.711)));
        else r = -20.774 / te;
        return r / 3600;
    }

    private static double geometricAltitude(long t, double lat, double lon) {
        return position(t, lat, lon, false)[1];
    }

    /** Sunrise, sunset and solar noon for a local calendar day. */
    public static final class Day {
        /** Epoch millis, or -1 if the event doesn't happen that day. */
        public long sunrise = -1, sunset = -1, noon;
        public double noonAltitude;
        /** When there's no sunrise or sunset: true if the sun stays up all day. */
        public boolean alwaysUp, alwaysDown;
    }

    public static Day day(LocalDate date, ZoneId zone, double lat, double lon) {
        long start = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        Day d = new Day();
        long step = 10 * 60000L;
        double prev = geometricAltitude(start, lat, lon) - RISE_SET_ALTITUDE;
        double best = -1e9;
        boolean anyUp = prev > 0;
        for (long t = start; t < end; ) {
            long t2 = Math.min(t + step, end);
            double cur = geometricAltitude(t2, lat, lon) - RISE_SET_ALTITUDE;
            if (prev <= 0 && cur > 0 && d.sunrise < 0) d.sunrise = crossing(t, t2, lat, lon);
            if (prev > 0 && cur <= 0) d.sunset = crossing(t, t2, lat, lon);
            if (cur > 0) anyUp = true;
            if (cur > best) {
                best = cur;
                d.noon = t2;
            }
            prev = cur;
            t = t2;
        }
        // refine solar noon (max altitude) by golden-section search around the best sample
        long a = Math.max(start, d.noon - step), b = Math.min(end, d.noon + step);
        for (int i = 0; i < 40; i++) {
            long m1 = a + (b - a) / 3, m2 = b - (b - a) / 3;
            if (geometricAltitude(m1, lat, lon) < geometricAltitude(m2, lat, lon)) a = m1; else b = m2;
        }
        d.noon = (a + b) / 2;
        d.noonAltitude = position(d.noon, lat, lon, true)[1];
        if (d.sunrise < 0 && d.sunset < 0) {
            d.alwaysUp = anyUp;
            d.alwaysDown = !anyUp;
        }
        return d;
    }

    private static long crossing(long a, long b, double lat, double lon) {
        double fa = geometricAltitude(a, lat, lon) - RISE_SET_ALTITUDE;
        while (b - a > 1000) {
            long mid = (a + b) / 2;
            double fm = geometricAltitude(mid, lat, lon) - RISE_SET_ALTITUDE;
            if ((fm > 0) == (fa > 0)) {
                a = mid;
                fa = fm;
            } else {
                b = mid;
            }
        }
        return (a + b) / 2;
    }

    private static double declinationAtNoonUtc(LocalDate d) {
        long t = ZonedDateTime.of(d.atTime(12, 0), ZoneOffset.UTC).toInstant().toEpochMilli();
        return position(t, 0, 0, false)[2];
    }

    /** Date of the June solstice (largest solar declination) in the given year. */
    public static LocalDate juneSolstice(int year) {
        return extreme(LocalDate.of(year, Month.JUNE, 14), 14, true);
    }

    /** Date of the December solstice (smallest solar declination) in the given year. */
    public static LocalDate decemberSolstice(int year) {
        return extreme(LocalDate.of(year, Month.DECEMBER, 14), 14, false);
    }

    /** Date of the March equinox (declination closest to zero) in the given year. */
    public static LocalDate marchEquinox(int year) {
        return nearestZero(LocalDate.of(year, Month.MARCH, 15), 12);
    }

    /** Date of the September equinox in the given year. */
    public static LocalDate septemberEquinox(int year) {
        return nearestZero(LocalDate.of(year, Month.SEPTEMBER, 17), 12);
    }

    private static LocalDate extreme(LocalDate from, int days, boolean max) {
        LocalDate best = from;
        double bestV = declinationAtNoonUtc(from);
        for (int i = 1; i < days; i++) {
            LocalDate d = from.plusDays(i);
            double v = declinationAtNoonUtc(d);
            if (max ? v > bestV : v < bestV) {
                bestV = v;
                best = d;
            }
        }
        return best;
    }

    private static LocalDate nearestZero(LocalDate from, int days) {
        LocalDate best = from;
        double bestV = Math.abs(declinationAtNoonUtc(from));
        for (int i = 1; i < days; i++) {
            LocalDate d = from.plusDays(i);
            double v = Math.abs(declinationAtNoonUtc(d));
            if (v < bestV) {
                bestV = v;
                best = d;
            }
        }
        return best;
    }

    static double mod360(double a) {
        a %= 360;
        return a < 0 ? a + 360 : a;
    }
}
