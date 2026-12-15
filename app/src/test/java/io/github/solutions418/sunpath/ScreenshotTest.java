package io.github.solutions418.sunpath;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.hardware.SensorManager;
import android.location.Location;
import android.view.View;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.TimeZone;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

/**
 * Renders the real activity off-device over a synthetic sky (there's no camera
 * here), with a fixed place, time and phone orientation. Writes PNGs to
 * app/build/screenshots/.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "w411dp-h891dp-port-xxhdpi")
public class ScreenshotTest {

    private static final double LAT = 40.0150, LON = -105.2705;

    @After
    public void tearDown() {
        MainActivity.testNow = 0;
    }

    private MainActivity start(int hour, int minute) {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Denver"));
        MainActivity.testNow = ZonedDateTime.of(2026, 12, 15, hour, minute, 0, 0,
                ZoneId.of("America/Denver")).toInstant().toEpochMilli();
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        // A typical main camera: 4.3 mm lens over a 5.6 mm wide sensor, 1440x1080 preview.
        a.onPreviewConfigured(1440, 1080, 4.3f, 5.6f);
        Location l = new Location("gps");
        l.setLatitude(LAT);
        l.setLongitude(LON);
        l.setAltitude(1655);
        l.setAccuracy(4);
        l.setTime(MainActivity.testNow);
        a.onLocation(l);
        ShadowLooper.idleMainLooper();
        return a;
    }

    @Test
    public void lookingSouth() throws Exception {
        MainActivity a = start(13, 0);
        // The phone reads magnetic north; point it at true azimuth 185, 32 degrees up.
        double decl = new android.hardware.GeomagneticField((float) LAT, (float) LON, 1655,
                MainActivity.testNow).getDeclination();
        a.setOrientationForTest(Projector.uprightMatrix(185 - decl, 32));
        a.setAccuracyForTest(SensorManager.SENSOR_STATUS_ACCURACY_HIGH);
        ShadowLooper.idleMainLooper();

        String rs = ((TextView) a.findViewById(R.id.rise_set)).getText().toString();
        assertTrue(rs, rs.startsWith("Sunrise 7:1") && rs.contains("Sunset 4:3"));
        String heading = ((TextView) a.findViewById(R.id.view_heading)).getText().toString();
        assertTrue(heading, heading.startsWith("View: 185° S true, 32° up"));
        // (Robolectric has no orientation sensor, so the warning may say that, but not "poor compass")
        String warn = ((TextView) a.findViewById(R.id.warning)).getText().toString();
        assertTrue(warn, !warn.contains("Compass accuracy"));
        a.findViewById(R.id.warning).setVisibility(View.GONE);
        render(a, "portrait");

        a.findViewById(R.id.snapshot).performClick();
        Bitmap snap = a.lastSnapshot;
        assertNotNull(snap);
        save(snap, "snapshot");
    }

    @Test
    public void calibrationPrompt() throws Exception {
        MainActivity a = start(10, 0);
        a.setOrientationForTest(Projector.uprightMatrix(150, 20));
        a.setAccuracyForTest(SensorManager.SENSOR_STATUS_ACCURACY_LOW);
        assertEquals(View.VISIBLE, a.findViewById(R.id.warning).getVisibility());
        a.findViewById(R.id.calibrate).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.calibration_card).getVisibility());
        a.findViewById(R.id.nudge).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.nudge_panel).getVisibility());
        ShadowLooper.idleMainLooper();
        render(a, "calibrate");
    }

    private void render(MainActivity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        assertTrue(root.getWidth() > 0 && root.getHeight() > 0);
        a.getWindow().setBackgroundDrawable(null);
        a.findViewById(R.id.root).setBackground(null);
        Bitmap bmp = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF000000);
        View pv = a.findViewById(R.id.preview);
        int[] loc = new int[2];
        pv.getLocationInWindow(loc);
        drawFakeScene(c, a, loc[0], loc[1], pv.getWidth(), pv.getHeight());
        pv.setVisibility(View.INVISIBLE); // draws white in Robolectric
        root.draw(c);
        pv.setVisibility(View.VISIBLE);
        save(bmp, name);
    }

    /** Sky, ground and a few trees and a roof where the camera picture would be. */
    private static void drawFakeScene(Canvas c, MainActivity a, int x, int y, int w, int h) {
        OverlayView ov = a.findViewById(R.id.overlay);
        Projector p = ov.projector();
        float[] v = SunPath.enu(p.viewAzimuth(), 0), s = new float[2];
        p.project(v[0], v[1], v[2], s);
        float horizon = s[1];
        c.save();
        c.clipRect(x, y, x + w, y + h);
        Paint sky = new Paint();
        sky.setShader(new LinearGradient(0, y, 0, horizon, 0xFF3F7FBF, 0xFFB8D4EA, Shader.TileMode.CLAMP));
        c.drawRect(x, y, x + w, horizon, sky);
        Paint ground = new Paint(Paint.ANTI_ALIAS_FLAG);
        ground.setColor(0xFF4E5B3A);
        c.drawRect(x, horizon, x + w, y + h, ground);
        Paint tree = new Paint(Paint.ANTI_ALIAS_FLAG);
        tree.setColor(0xFF203020);
        float[][] trees = {{0.12f, 0.16f}, {0.30f, 0.10f}, {0.78f, 0.22f}, {0.93f, 0.13f}};
        for (float[] t : trees) {
            float tx = x + t[0] * w, th = t[1] * h, tw = th * 0.45f;
            Path tri = new Path();
            tri.moveTo(tx, horizon - th);
            tri.lineTo(tx - tw / 2, horizon + 4);
            tri.lineTo(tx + tw / 2, horizon + 4);
            tri.close();
            c.drawPath(tri, tree);
        }
        Paint roof = new Paint(Paint.ANTI_ALIAS_FLAG);
        roof.setColor(0xFF5D4037);
        Path r = new Path();
        r.moveTo(x + 0.45f * w, horizon + 6);
        r.lineTo(x + 0.52f * w, horizon - 0.07f * h);
        r.lineTo(x + 0.68f * w, horizon - 0.07f * h);
        r.lineTo(x + 0.72f * w, horizon + 6);
        r.close();
        c.drawPath(r, roof);
        c.restore();
    }

    private static void save(Bitmap bmp, String name) throws Exception {
        File dir = new File("build/screenshots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
