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

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.DateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements SensorEventListener, CameraController.Listener {

    private static final int REQ_PERMS = 1;
    private static final String[] COMPASS = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"};

    private SharedPreferences prefs;
    private CameraLayout cameraLayout;
    private TextureView preview;
    private OverlayView overlay;
    private TextView riseSet, noon, sunNow, viewHeading, locationText, legend, warning, message,
            nudgeValues, calibrationStatus;
    private View messagePanel, nudgePanel, calibrationCard, flash;
    private Button messageButton;

    private CameraController camera;
    private SensorManager sensors;
    private Sensor rotationSensor, magSensor, accelSensor;
    private LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    // orientation
    private final float[] quat = new float[4];
    private boolean haveQuat;
    private final float[] rot = new float[9], remapped = new float[9];
    private final float[] gravity = new float[3], geomag = new float[3];
    private boolean haveGravity, haveGeomag;
    private int magAccuracy = -1;
    private float headingAccuracyDeg = -1;
    private float fieldStrength;
    private long lastHeadingText;
    private boolean calibrationPromptShown;

    // location & sun
    private Location location;
    private boolean locationLive;
    private double declination;
    private double modelLat = Double.NaN, modelLon = Double.NaN;
    private LocalDate modelDate;
    private ZoneId modelZone;
    private SolarCalc.Day today;

    private double yaw, pitch, fovScale = 1;
    private boolean nudging;
    private boolean askedThisResume;

    /** Fixed clock for off-device rendering tests; 0 = real time. */
    static long testNow;

    static long now() {
        return testNow != 0 ? testNow : System.currentTimeMillis();
    }

    // A full implementation, not a lambda: before Android 11 the other methods
    // have no default bodies, so a lambda crashes (AbstractMethodError) when
    // location is switched on or off while the app is open.
    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            onLocation(l);
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
            updateMessage();
        }

        @Override
        public void onProviderDisabled(String provider) {
            updateMessage();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateSun();
            handler.postDelayed(this, 10000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        View ui = findViewById(R.id.ui);
        View root = findViewById(R.id.root);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                ui.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }

        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        yaw = prefs.getFloat("yaw", 0);
        pitch = prefs.getFloat("pitch", 0);
        fovScale = prefs.getFloat("fov_scale", 1);

        cameraLayout = findViewById(R.id.camera_layout);
        preview = findViewById(R.id.preview);
        overlay = findViewById(R.id.overlay);
        riseSet = findViewById(R.id.rise_set);
        noon = findViewById(R.id.noon);
        sunNow = findViewById(R.id.sun_now);
        viewHeading = findViewById(R.id.view_heading);
        locationText = findViewById(R.id.location);
        legend = findViewById(R.id.legend);
        warning = findViewById(R.id.warning);
        messagePanel = findViewById(R.id.message_panel);
        message = findViewById(R.id.message);
        messageButton = findViewById(R.id.message_button);
        nudgePanel = findViewById(R.id.nudge_panel);
        nudgeValues = findViewById(R.id.nudge_values);
        calibrationCard = findViewById(R.id.calibration_card);
        calibrationStatus = findViewById(R.id.calibration_status);
        flash = findViewById(R.id.flash);

        overlay.setUse24h(android.text.format.DateFormat.is24HourFormat(this));
        overlay.setOffsets(yaw, pitch, fovScale);
        cameraLayout.setFocalListener(overlay::setBaseFocal);
        camera = new CameraController(this, preview, this);

        findViewById(R.id.calibrate).setOnClickListener(v -> showCalibration(true));
        findViewById(R.id.calibration_done).setOnClickListener(v -> showCalibration(false));
        warning.setOnClickListener(v -> showCalibration(true));
        findViewById(R.id.nudge).setOnClickListener(v -> setNudging(!nudging));
        findViewById(R.id.nudge_done).setOnClickListener(v -> setNudging(false));
        findViewById(R.id.nudge_reset).setOnClickListener(v -> {
            yaw = 0;
            pitch = 0;
            fovScale = 1;
            overlay.setOffsets(0, 0, 1);
            saveOffsets();
            updateNudgeText();
        });
        findViewById(R.id.snapshot).setOnClickListener(v -> snapshot());
        findViewById(R.id.about).setOnClickListener(v -> showAbout());

        sensors = getSystemService(SensorManager.class);
        if (sensors != null) {
            rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            magSensor = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            accelSensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        locationManager = getSystemService(LocationManager.class);

        // Start from the last saved location so the paths show straight away.
        if (prefs.contains("lat")) {
            Location l = new Location("saved");
            l.setLatitude(Double.longBitsToDouble(prefs.getLong("lat", 0)));
            l.setLongitude(Double.longBitsToDouble(prefs.getLong("lon", 0)));
            l.setAltitude(prefs.getFloat("alt", 0));
            l.setAccuracy(prefs.getFloat("acc", 0));
            l.setTime(prefs.getLong("time", 0));
            location = l;
        }
        refreshModel();
    }

    @Override
    protected void onResume() {
        super.onResume();
        askedThisResume = false;
        startEverything();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        stopEverything();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean locationGranted() {
        return granted(Manifest.permission.ACCESS_FINE_LOCATION)
                || granted(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    private void startEverything() {
        startSensors();
        boolean cam = granted(Manifest.permission.CAMERA);
        boolean loc = locationGranted();
        if (!cam || !loc) {
            if (!askedThisResume && !prefs.getBoolean("asked", false)) {
                askedThisResume = true;
                prefs.edit().putBoolean("asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERMS);
                return;
            }
        }
        if (cam) camera.start();
        if (loc) startLocation();
        updateMessage();
    }

    private void stopEverything() {
        if (sensors != null) sensors.unregisterListener(this);
        camera.stop();
        if (locationManager != null) locationManager.removeUpdates(locationListener);
        saveOffsets();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) return;
        if (granted(Manifest.permission.CAMERA)) camera.start();
        if (locationGranted()) startLocation();
        updateMessage();
    }

    private void updateMessage() {
        boolean cam = granted(Manifest.permission.CAMERA);
        boolean loc = locationGranted();
        String text = null;
        if (!loc) text = getString(R.string.perm_location_denied);
        else if (locationManager != null && !locationManager.isLocationEnabled()) text = getString(R.string.location_off);
        else if (!cam) text = getString(R.string.perm_camera_denied);
        if (text == null) {
            messagePanel.setVisibility(View.GONE);
            return;
        }
        message.setText(text);
        messagePanel.setVisibility(View.VISIBLE);
        boolean canAsk = (!cam && shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                || (!loc && shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION));
        if (loc && cam) {
            messageButton.setText(R.string.open_settings);
            messageButton.setOnClickListener(v ->
                    startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        } else if (canAsk) {
            messageButton.setText(R.string.allow);
            messageButton.setOnClickListener(v -> requestPermissions(new String[]{
                    Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERMS));
        } else {
            messageButton.setText(R.string.open_settings);
            messageButton.setOnClickListener(v -> startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null))));
        }
    }

    // ---------------------------------------------------------------- camera

    @Override
    public void onPreviewConfigured(int longPx, int shortPx, float focalMm, float cropMm) {
        cameraLayout.setPreview(longPx, shortPx, focalMm, cropMm);
    }

    @Override
    public void onCameraError(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- location

    private void startLocation() {
        if (locationManager == null) return;
        List<String> all = locationManager.getAllProviders();
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!all.contains(p)) continue;
            try {
                Location last = locationManager.getLastKnownLocation(p);
                if (last != null && now() - last.getTime() < 6 * 3600_000L) {
                    onLocation(last);
                }
                locationManager.requestLocationUpdates(p, 5000, 0, locationListener, Looper.getMainLooper());
            } catch (SecurityException | IllegalArgumentException ignored) {
                // e.g. approximate-only permission on some versions
            }
        }
    }

    void onLocation(Location l) {
        if (!isBetter(l)) return;
        location = l;
        locationLive = true;
        prefs.edit()
                .putLong("lat", Double.doubleToLongBits(l.getLatitude()))
                .putLong("lon", Double.doubleToLongBits(l.getLongitude()))
                .putFloat("alt", (float) l.getAltitude())
                .putFloat("acc", l.getAccuracy())
                .putLong("time", l.getTime())
                .apply();
        refreshModel();
    }

    private boolean isBetter(Location l) {
        if (location == null || !locationLive) return true;
        long dt = l.getTime() - location.getTime();
        if (dt > 120_000) return true;
        if (dt < -120_000) return false;
        float da = l.getAccuracy() - location.getAccuracy();
        return da < 0 || (dt > 0 && da < 50);
    }

    // ---------------------------------------------------------------- sun model

    /** Rebuilds the paths if the location moved, the day changed or the time zone changed. */
    private void refreshModel() {
        if (location == null) {
            updateTexts();
            return;
        }
        double lat = location.getLatitude(), lon = location.getLongitude();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate date = java.time.Instant.ofEpochMilli(now()).atZone(zone).toLocalDate();
        declination = new GeomagneticField((float) lat, (float) lon,
                (float) (location.hasAltitude() ? location.getAltitude() : 0),
                now()).getDeclination();
        overlay.setDeclination(declination);

        float[] dist = new float[1];
        if (!Double.isNaN(modelLat)) Location.distanceBetween(lat, lon, modelLat, modelLon, dist);
        boolean moved = Double.isNaN(modelLat) || dist[0] > 300;
        if (moved || !date.equals(modelDate) || !zone.equals(modelZone)) {
            modelLat = lat;
            modelLon = lon;
            modelDate = date;
            modelZone = zone;
            buildTracks(date, zone, lat, lon);
        }
        updateSun();
    }

    private void buildTracks(LocalDate date, ZoneId zone, double lat, double lon) {
        int year = date.getYear();
        LocalDate june = SolarCalc.juneSolstice(year), dec = SolarCalc.decemberSolstice(year);
        LocalDate mar = SolarCalc.marchEquinox(year), sep = SolarCalc.septemberEquinox(year);
        boolean north = lat >= 0;
        int cToday = getColor(R.color.path_today), cSummer = getColor(R.color.path_summer),
                cEq = getColor(R.color.path_equinox), cWinter = getColor(R.color.path_winter);
        List<OverlayView.Track> tracks = new ArrayList<>();
        tracks.add(new OverlayView.Track(new SunPath(north ? june : dec, zone, lat, lon), cSummer, false));
        tracks.add(new OverlayView.Track(new SunPath(mar, zone, lat, lon), cEq, false));
        tracks.add(new OverlayView.Track(new SunPath(north ? dec : june, zone, lat, lon), cWinter, false));
        tracks.add(new OverlayView.Track(new SunPath(date, zone, lat, lon), cToday, true));
        overlay.setTracks(tracks);
        today = SolarCalc.day(date, zone, lat, lon);

        DateTimeFormatter md = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault());
        SpannableStringBuilder b = new SpannableStringBuilder();
        legendItem(b, getString(R.string.legend_today) + " (" + md.format(date) + ")", cToday);
        legendItem(b, getString(R.string.legend_summer, md.format(north ? june : dec)), cSummer);
        legendItem(b, getString(R.string.legend_equinox, md.format(mar), md.format(sep)), cEq);
        legendItem(b, getString(R.string.legend_winter, md.format(north ? dec : june)), cWinter);
        legend.setText(b);
    }

    private static void legendItem(SpannableStringBuilder b, String label, int color) {
        if (b.length() > 0) b.append("   ");
        int s = b.length();
        b.append("● ");
        b.setSpan(new ForegroundColorSpan(color), s, s + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int t = b.length();
        b.append(label.replace(' ', ' '));
        b.setSpan(new ForegroundColorSpan(color), t, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void updateSun() {
        if (location != null) {
            if (modelDate != null && (!java.time.Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate().equals(modelDate)
                    || !ZoneId.systemDefault().equals(modelZone))) {
                refreshModel();
                return;
            }
            double[] p = SolarCalc.position(now(),
                    location.getLatitude(), location.getLongitude(), true);
            overlay.setSun(p[0], p[1]);
        }
        updateTexts();
    }

    private String time(long t) {
        DateFormat f = android.text.format.DateFormat.getTimeFormat(this);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(t));
    }

    private static String compassPoint(double az) {
        return COMPASS[(int) Math.round(SolarCalc.mod360(az) / 22.5) % 16];
    }

    private void updateTexts() {
        if (location == null) {
            riseSet.setText(R.string.waiting_location);
            noon.setText("");
            sunNow.setText("");
            locationText.setText("");
            return;
        }
        if (today != null) {
            if (today.alwaysUp) riseSet.setText(R.string.always_up);
            else if (today.alwaysDown) riseSet.setText(R.string.always_down);
            else riseSet.setText(getString(R.string.sunrise_sunset,
                    today.sunrise >= 0 ? time(today.sunrise) : "–",
                    today.sunset >= 0 ? time(today.sunset) : "–"));
            String zoneName = TimeZone.getDefault().getDisplayName(
                    TimeZone.getDefault().inDaylightTime(new Date()), TimeZone.SHORT, Locale.getDefault());
            String n;
            if (today.sunrise >= 0 && today.sunset > today.sunrise) {
                long mins = (today.sunset - today.sunrise) / 60000;
                n = getString(R.string.noon_daylength, time(today.noon),
                        Math.round(today.noonAltitude), (int) (mins / 60), (int) (mins % 60));
            } else {
                n = getString(R.string.noon_only, time(today.noon), Math.round(today.noonAltitude));
            }
            noon.setText(n + " · " + getString(R.string.times_in, zoneName));
        }
        double[] p = SolarCalc.position(now(),
                location.getLatitude(), location.getLongitude(), true);
        int az = (int) Math.round(p[0]) % 360;
        if (p[1] >= 0) sunNow.setText(getString(R.string.sun_position, az, compassPoint(p[0]), Math.round(p[1])));
        else sunNow.setText(getString(R.string.sun_position_down, az, compassPoint(p[0]), Math.round(-p[1])));

        String latLon = formatLatLon(location.getLatitude(), location.getLongitude());
        String decl = String.format(Locale.getDefault(), "%.1f° %s",
                Math.abs(declination), declination >= 0 ? "E" : "W");
        if (locationLive) {
            locationText.setText(getString(R.string.location_line, latLon,
                    Math.round(location.getAccuracy()), decl));
        } else {
            String when = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                    .format(java.time.Instant.ofEpochMilli(location.getTime()).atZone(ZoneId.systemDefault()));
            locationText.setText(getString(R.string.location_saved, latLon, when, decl));
        }
    }

    static String formatLatLon(double lat, double lon) {
        return String.format(Locale.getDefault(), "%.5f° %s, %.5f° %s",
                Math.abs(lat), lat >= 0 ? "N" : "S", Math.abs(lon), lon >= 0 ? "E" : "W");
    }

    // ---------------------------------------------------------------- sensors

    private void startSensors() {
        if (sensors == null) return;
        if (rotationSensor != null) {
            sensors.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
        } else if (accelSensor != null && magSensor != null) {
            sensors.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME);
        }
        if (magSensor != null) {
            sensors.registerListener(this, magSensor,
                    rotationSensor != null ? SensorManager.SENSOR_DELAY_UI : SensorManager.SENSOR_DELAY_GAME);
        }
        if (rotationSensor == null && (accelSensor == null || magSensor == null)) {
            warning.setText(R.string.no_orientation_sensor);
            warning.setVisibility(View.VISIBLE);
            warning.setOnClickListener(null);
        }
        handler.postDelayed(this::maybePromptCalibration, 2500);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            float[] q = new float[4];
            SensorManager.getQuaternionFromVector(q, e.values); // w, x, y, z
            smooth(q);
            if (e.values.length > 4 && e.values[4] >= 0) headingAccuracyDeg = (float) Math.toDegrees(e.values[4]);
            SensorManager.getRotationMatrixFromVector(rot, new float[]{quat[1], quat[2], quat[3], quat[0]});
            applyRotation();
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            fieldStrength = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1]
                    + e.values[2] * e.values[2]);
            lowPass(e.values, geomag, haveGeomag);
            haveGeomag = true;
            if (e.accuracy != magAccuracy) onAccuracyChanged(e.sensor, e.accuracy);
            if (rotationSensor == null) fallbackRotation();
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            lowPass(e.values, gravity, haveGravity);
            haveGravity = true;
            fallbackRotation();
        }
    }

    private static void lowPass(float[] in, float[] out, boolean have) {
        for (int i = 0; i < 3; i++) out[i] = have ? out[i] + 0.15f * (in[i] - out[i]) : in[i];
    }

    private void fallbackRotation() {
        if (haveGravity && haveGeomag && SensorManager.getRotationMatrix(rot, null, gravity, geomag)) {
            applyRotation();
        }
    }

    private void smooth(float[] q) {
        if (!haveQuat) {
            System.arraycopy(q, 0, quat, 0, 4);
            haveQuat = true;
            return;
        }
        float dot = 0;
        for (int i = 0; i < 4; i++) dot += q[i] * quat[i];
        float sign = dot < 0 ? -1 : 1;
        float n = 0;
        for (int i = 0; i < 4; i++) {
            quat[i] += 0.3f * (sign * q[i] - quat[i]);
            n += quat[i] * quat[i];
        }
        n = (float) Math.sqrt(n);
        for (int i = 0; i < 4; i++) quat[i] /= n;
    }

    private void applyRotation() {
        @SuppressWarnings("deprecation")
        android.view.Display d = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? getDisplay() : getWindowManager().getDefaultDisplay();
        int r = d != null ? d.getRotation() : Surface.ROTATION_0;
        float[] m = rot;
        if (r != Surface.ROTATION_0) {
            int x, y;
            switch (r) {
                case Surface.ROTATION_90: x = SensorManager.AXIS_Y; y = SensorManager.AXIS_MINUS_X; break;
                case Surface.ROTATION_180: x = SensorManager.AXIS_MINUS_X; y = SensorManager.AXIS_MINUS_Y; break;
                default: x = SensorManager.AXIS_MINUS_Y; y = SensorManager.AXIS_X; break;
            }
            SensorManager.remapCoordinateSystem(rot, x, y, remapped);
            m = remapped;
        }
        overlay.setRotation(m);
        long now = System.currentTimeMillis();
        if (now - lastHeadingText > 250) {
            lastHeadingText = now;
            updateHeadingText();
        }
    }

    private void updateHeadingText() {
        if (!overlay.hasOrientation()) {
            viewHeading.setText("");
            return;
        }
        Projector p = overlay.projector();
        overlay.updateProjector(overlay.getWidth(), overlay.getHeight());
        double az = p.viewAzimuth();
        viewHeading.setText(getString(R.string.camera_heading, (int) Math.round(az) % 360,
                compassPoint(az), Math.round(p.viewElevation()), accuracyText()));
    }

    private String accuracyText() {
        String s;
        switch (magAccuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH: s = getString(R.string.accuracy_high); break;
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM: s = getString(R.string.accuracy_medium); break;
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW: s = getString(R.string.accuracy_low); break;
            case SensorManager.SENSOR_STATUS_UNRELIABLE: s = getString(R.string.accuracy_unreliable); break;
            default: s = "checking…";
        }
        if (headingAccuracyDeg > 0 && headingAccuracyDeg < 180) {
            s += String.format(Locale.getDefault(), " (±%.0f°)", headingAccuracyDeg);
        }
        return s;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (sensor.getType() != Sensor.TYPE_MAGNETIC_FIELD) return;
        magAccuracy = accuracy;
        updateWarning();
        calibrationStatus.setText(getString(R.string.calibrate_status, accuracyText()));
    }

    private boolean compassPoor() {
        return magAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
                || magAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW;
    }

    private void updateWarning() {
        if (rotationSensor == null && (accelSensor == null || magSensor == null)) return;
        String w = null;
        if (compassPoor()) w = getString(R.string.compass_warning, accuracyText());
        else if (fieldStrength > 70 || (fieldStrength > 0 && fieldStrength < 20)) {
            w = getString(R.string.interference_warning, Math.round(fieldStrength));
        }
        warning.setVisibility(w == null ? View.GONE : View.VISIBLE);
        if (w != null) warning.setText(w);
    }

    private void maybePromptCalibration() {
        if (!calibrationPromptShown && compassPoor() && !isFinishing()) {
            calibrationPromptShown = true;
            showCalibration(true);
        }
    }

    private void showCalibration(boolean show) {
        if (show) {
            calibrationPromptShown = true;
            calibrationStatus.setText(getString(R.string.calibrate_status, accuracyText()));
        }
        calibrationCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) findViewById(R.id.figure8).invalidate();
    }

    // ---------------------------------------------------------------- nudge

    private void setNudging(boolean on) {
        nudging = on;
        nudgePanel.setVisibility(on ? View.VISIBLE : View.GONE);
        overlay.setNudgeMode(on, (y, p, s) -> {
            yaw = y;
            pitch = p;
            fovScale = s;
            updateNudgeText();
        });
        if (!on) saveOffsets();
        updateNudgeText();
    }

    private void updateNudgeText() {
        String h = getString(yaw >= 0 ? R.string.right : R.string.left, Math.abs(yaw));
        String v = getString(pitch >= 0 ? R.string.up : R.string.down, Math.abs(pitch));
        nudgeValues.setText(getString(R.string.nudge_values, h, v, Math.round(fovScale * 100)));
    }

    private void saveOffsets() {
        prefs.edit().putFloat("yaw", (float) yaw).putFloat("pitch", (float) pitch)
                .putFloat("fov_scale", (float) fovScale).apply();
    }

    // ---------------------------------------------------------------- snapshot

    private void snapshot() {
        int sw = overlay.getWidth(), sh = overlay.getHeight();
        if (sw <= 0 || sh <= 0) return;
        Bitmap cam = camera.isStreaming() ? preview.getBitmap() : null;
        // The picture is the camera frame (or the whole screen without a camera), with an info band below.
        android.graphics.Rect r = cam != null
                ? new android.graphics.Rect(Math.max(0, preview.getLeft()), Math.max(0, preview.getTop()),
                        Math.min(sw, preview.getRight()), Math.min(sh, preview.getBottom()))
                : new android.graphics.Rect(0, 0, sw, sh);
        if (r.width() <= 0 || r.height() <= 0) r.set(0, 0, sw, sh);
        List<CharSequence> lines = stampLines();
        float stampH = stampHeight(lines.size());
        Bitmap out = Bitmap.createBitmap(r.width(), r.height() + Math.round(stampH), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.save();
        c.clipRect(0, 0, r.width(), r.height());
        c.translate(-r.left, -r.top);
        if (cam != null) {
            c.drawBitmap(cam, preview.getLeft(), preview.getTop(), null);
            cam.recycle();
        } else {
            Paint sky = new Paint();
            sky.setShader(new LinearGradient(0, 0, 0, sh, 0xFF0D2A4A, 0xFF1B4F7A, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, sw, sh, sky);
        }
        overlay.drawOverlay(c, sw, sh);
        c.restore();
        drawStamp(c, r.width(), r.height(), lines);

        flash.animate().cancel();
        flash.setAlpha(0.8f);
        flash.animate().alpha(0).setDuration(350).start();

        String name = "SunPath_" + DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
                .format(java.time.LocalDateTime.now()) + ".jpg";
        lastSnapshot = out;
        io.execute(() -> {
            String err = save(out, name);
            runOnUiThread(() -> Toast.makeText(this,
                    err == null ? getString(R.string.saved) : getString(R.string.save_failed, err),
                    Toast.LENGTH_LONG).show());
        });
    }

    /** Last snapshot bitmap (kept for tests). */
    Bitmap lastSnapshot;

    private String save(Bitmap bmp, String name) {
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SunPath");
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return "MediaStore insert failed";
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null || !bmp.compress(Bitmap.CompressFormat.JPEG, 92, os)) return "write failed";
            }
            v.clear();
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return null;
        } catch (Exception e) {
            if (uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
            return String.valueOf(e.getMessage());
        }
    }

    private List<CharSequence> stampLines() {
        List<CharSequence> lines = new ArrayList<>();
        String when = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .format(java.time.Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault())) + " "
                + ZoneId.systemDefault().getDisplayName(TextStyle.SHORT, Locale.getDefault());
        lines.add(getString(R.string.stamp_title, when));
        lines.add(riseSet.getText());
        lines.add(noon.getText());
        lines.add(sunNow.getText());
        lines.add(viewHeading.getText());
        lines.add(locationText.getText());
        if (Math.abs(yaw) > 0.05 || Math.abs(pitch) > 0.05 || Math.abs(fovScale - 1) > 0.005) {
            updateNudgeText();
            lines.add(nudgeValues.getText());
        }
        return lines;
    }

    private float stampHeight(int lineCount) {
        float u = getResources().getDisplayMetrics().density;
        return 10 * u * 2 + 16 * u * lineCount + 34 * u; // padding, lines, two-line legend
    }

    /** Info band under a snapshot: date, place, sunrise/sunset, view direction, legend. */
    private void drawStamp(Canvas c, int w, int top, List<CharSequence> lines) {
        float u = getResources().getDisplayMetrics().density;
        float lh = 16 * u, pad = 10 * u;
        Paint bg = new Paint();
        bg.setColor(0xFF101418);
        c.drawRect(0, top, w, top + stampHeight(lines.size()), bg);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(12 * u);
        float y = top + pad + 12 * u;
        for (int i = 0; i < lines.size(); i++) {
            p.setColor(i == 0 ? Color.WHITE : 0xFFCFD8DC);
            p.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            c.drawText(lines.get(i).toString(), pad, y, p);
            y += lh;
        }
        // legend, from the legend TextView's coloured spans (dot span, label span, ...)
        CharSequence lg = legend.getText();
        float x = pad;
        y += 2 * u;
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(11 * u);
        if (lg instanceof Spanned) {
            Spanned sp = (Spanned) lg;
            ForegroundColorSpan[] spans = sp.getSpans(0, sp.length(), ForegroundColorSpan.class);
            for (int i = 1; i < spans.length; i += 2) {
                String label = sp.subSequence(sp.getSpanStart(spans[i]), sp.getSpanEnd(spans[i])).toString()
                        .replace('\u00A0', ' ');
                p.setColor(spans[i].getForegroundColor());
                float tw = p.measureText(label);
                if (x > pad && x + 12 * u + tw > w - pad) {
                    y += 15 * u;
                    x = pad;
                }
                c.drawCircle(x + 4 * u, y - 4 * u, 4 * u, p);
                c.drawText(label, x + 12 * u, y, p);
                x += 12 * u + tw + 14 * u;
            }
        }
    }

    // ---------------------------------------------------------------- test hooks

    /** For off-device rendering tests. */
    void setOrientationForTest(float[] rotation) {
        if (sensors != null) sensors.unregisterListener(this);
        overlay.setRotation(rotation);
        updateHeadingText();
    }

    void setAccuracyForTest(int accuracy) {
        magAccuracy = accuracy;
        updateWarning();
    }

    private void showAbout() {
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(R.string.app_name)
                .setIcon(R.mipmap.ic_launcher)
                .setMessage(Html.fromHtml(getString(R.string.about_html, BuildConfig.VERSION_NAME),
                        Html.FROM_HTML_MODE_LEGACY))
                .setPositiveButton(R.string.close, null)
                .show();
        TextView message = d.findViewById(android.R.id.message);
        if (message != null) {
            message.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }
}
