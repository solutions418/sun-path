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
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * The sun's path across the sky for one local calendar day, as unit vectors in
 * a true-north East/North/Up frame. Only the part above the horizon is kept.
 */
public final class SunPath {

    /** One whole-hour position of the sun (local clock time). */
    public static final class HourMark {
        public final int hour;
        public final long time;
        public final float x, y, z;
        public final double azimuth, altitude;

        HourMark(int hour, long time, double az, double alt) {
            this.hour = hour;
            this.time = time;
            this.azimuth = az;
            this.altitude = alt;
            float[] v = enu(az, alt);
            x = v[0];
            y = v[1];
            z = v[2];
        }
    }

    public static final long SAMPLE_MS = 3 * 60000L;

    public final LocalDate date;
    /** Above-horizon stretches, each a flat array of x,y,z triples. */
    public final List<float[]> segments = new ArrayList<>();
    public final List<HourMark> hours = new ArrayList<>();

    public SunPath(LocalDate date, ZoneId zone, double lat, double lon) {
        this.date = date;
        long start = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();

        List<Float> cur = null;
        double[] prev = null;
        for (long t = start; t <= end; t += SAMPLE_MS) {
            double[] p = SolarCalc.position(t, lat, lon, true);
            boolean up = p[1] >= 0;
            if (prev != null && (prev[1] >= 0) != up) {
                // add the exact horizon crossing so segments end on the horizon
                double f = prev[1] / (prev[1] - p[1]);
                double az = interpAz(prev[0], p[0], f);
                float[] v = enu(az, 0);
                if (cur == null) cur = new ArrayList<>();
                add(cur, v);
                if (!up) {
                    segments.add(toArray(cur));
                    cur = null;
                }
            }
            if (up) {
                if (cur == null) cur = new ArrayList<>();
                add(cur, enu(p[0], p[1]));
            }
            prev = p;
        }
        if (cur != null && cur.size() >= 6) segments.add(toArray(cur));

        long lastTime = Long.MIN_VALUE;
        for (int h = 0; h < 24; h++) {
            long t = ZonedDateTime.of(date, LocalTime.of(h, 0), zone).toInstant().toEpochMilli();
            if (t == lastTime) continue; // DST gap resolves two hours to one instant
            lastTime = t;
            double[] p = SolarCalc.position(t, lat, lon, true);
            if (p[1] >= 0) hours.add(new HourMark(h, t, p[0], p[1]));
        }
    }

    /** Unit vector (east, north, up) for a true azimuth/altitude in degrees. */
    public static float[] enu(double azDeg, double altDeg) {
        double az = Math.toRadians(azDeg), alt = Math.toRadians(altDeg);
        double c = Math.cos(alt);
        return new float[]{(float) (Math.sin(az) * c), (float) (Math.cos(az) * c), (float) Math.sin(alt)};
    }

    private static double interpAz(double a, double b, double f) {
        double d = ((b - a + 540) % 360) - 180;
        return SolarCalc.mod360(a + d * f);
    }

    private static void add(List<Float> l, float[] v) {
        l.add(v[0]);
        l.add(v[1]);
        l.add(v[2]);
    }

    private static float[] toArray(List<Float> l) {
        float[] a = new float[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }
}
