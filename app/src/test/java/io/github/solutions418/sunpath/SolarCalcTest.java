package io.github.solutions418.sunpath;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.Test;

/** Checks against published sunrise/sunset times and known solar geometry. */
public class SolarCalcTest {

    private static void assertTime(String want, long got, ZoneId zone) {
        LocalTime w = LocalTime.parse(want);
        LocalTime g = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(got), zone).toLocalTime();
        long diff = Math.abs(w.toSecondOfDay() - g.toSecondOfDay());
        assertTrue("want " + want + " got " + g, diff <= 120);
    }

    @Test
    public void londonMidsummer() {
        ZoneId z = ZoneId.of("Europe/London");
        SolarCalc.Day d = SolarCalc.day(LocalDate.of(2026, 6, 21), z, 51.5074, -0.1278);
        assertTime("04:43", d.sunrise, z);
        assertTime("21:21", d.sunset, z);
        assertTime("13:02", d.noon, z);
        assertEquals(90 - 51.5074 + 23.44, d.noonAltitude, 0.2);
    }

    @Test
    public void newYorkMidwinter() {
        ZoneId z = ZoneId.of("America/New_York");
        SolarCalc.Day d = SolarCalc.day(LocalDate.of(2026, 12, 21), z, 40.7128, -74.0060);
        assertTime("07:17", d.sunrise, z);
        assertTime("16:32", d.sunset, z);
        assertEquals(90 - 40.7128 - 23.44, d.noonAltitude, 0.2);
    }

    @Test
    public void sydneySummer() {
        ZoneId z = ZoneId.of("Australia/Sydney");
        SolarCalc.Day d = SolarCalc.day(LocalDate.of(2026, 12, 21), z, -33.8688, 151.2093);
        assertTime("05:41", d.sunrise, z);
        assertTime("20:05", d.sunset, z);
        // southern hemisphere: the sun is to the north at noon
        double[] p = SolarCalc.position(d.noon, -33.8688, 151.2093, true);
        assertTrue(p[0] < 5 || p[0] > 355);
    }

    @Test
    public void polarDayAndNight() {
        ZoneId z = ZoneId.of("Europe/Oslo");
        SolarCalc.Day winter = SolarCalc.day(LocalDate.of(2026, 12, 15), z, 69.65, 18.96);
        assertTrue(winter.alwaysDown);
        SolarCalc.Day summer = SolarCalc.day(LocalDate.of(2026, 6, 21), z, 69.65, 18.96);
        assertTrue(summer.alwaysUp);
        assertFalse(summer.alwaysDown);
    }

    @Test
    public void solsticesAndEquinoxes2026() {
        assertEquals(LocalDate.of(2026, 6, 21), SolarCalc.juneSolstice(2026));
        LocalDate dec = SolarCalc.decemberSolstice(2026);
        assertTrue(dec.toString(), dec.equals(LocalDate.of(2026, 12, 21)) || dec.equals(LocalDate.of(2026, 12, 22)));
        assertEquals(LocalDate.of(2026, 3, 20), SolarCalc.marchEquinox(2026));
        LocalDate sep = SolarCalc.septemberEquinox(2026);
        assertTrue(sep.toString(), sep.equals(LocalDate.of(2026, 9, 22)) || sep.equals(LocalDate.of(2026, 9, 23)));
    }

    @Test
    public void equinoxAtEquatorIsOverhead() {
        ZoneId z = ZoneId.of("UTC");
        SolarCalc.Day d = SolarCalc.day(LocalDate.of(2026, 3, 20), z, 0, 0);
        assertEquals(90, d.noonAltitude, 0.6);
        // about 12 hours (+ a few minutes for refraction and the sun's size)
        double hours = (d.sunset - d.sunrise) / 3600000.0;
        assertEquals(12.1, hours, 0.1);
    }

    @Test
    public void pathHasHourMarksAndStartsOnHorizon() {
        ZoneId z = ZoneId.of("America/Denver");
        SunPath p = new SunPath(LocalDate.of(2026, 6, 21), z, 40.0, -105.25);
        assertEquals(1, p.segments.size());
        float[] seg = p.segments.get(0);
        assertEquals(0, seg[2], 1e-3);              // starts on the horizon
        assertEquals(0, seg[seg.length - 1], 1e-3); // ends on the horizon
        // rises north of east in midsummer
        assertTrue(seg[1] > 0 && seg[0] > 0);
        // sunrise ~5:32, sunset ~20:31 MDT: whole hours 6..20 are above the horizon
        assertEquals(15, p.hours.size());
        assertEquals(6, p.hours.get(0).hour);
        assertEquals(20, p.hours.get(p.hours.size() - 1).hour);
        for (SunPath.HourMark m : p.hours) {
            assertEquals(1, m.x * m.x + m.y * m.y + m.z * m.z, 1e-4);
            assertTrue(m.altitude >= 0);
        }
    }
}
