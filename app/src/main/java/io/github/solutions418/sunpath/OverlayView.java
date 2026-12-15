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

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Draws the horizon, compass points, sun paths, hour marks and the sun over the camera view. */
public class OverlayView extends View {

    public interface NudgeListener {
        void onNudge(double yawDeg, double pitchDeg, double fovScale);
    }

    /** A path to draw, with its style. */
    public static final class Track {
        final SunPath path;
        final int color;
        final boolean primary;

        public Track(SunPath path, int color, boolean primary) {
            this.path = path;
            this.color = color;
            this.primary = primary;
        }
    }

    private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final Projector proj = new Projector();
    private final float[] rotation = Projector.uprightMatrix(180, 20);
    private boolean hasOrientation;
    private double declination, yaw, pitch, fovScale = 1;
    private float baseFocal; // 0 = derive from view height
    private final List<Track> tracks = new ArrayList<>();
    private float[] sunVec;
    private double sunAlt;
    private boolean use24h;
    private boolean nudgeMode;
    private NudgeListener nudgeListener;

    private final float dp;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] ca = new float[3], cb = new float[3], cc = new float[3], s = new float[2];

    private final List<android.graphics.RectF> labelBoxes = new ArrayList<>();
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;

    public OverlayView(Context context) {
        this(context, null);
    }

    public OverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        shadow.set(line);
        shadow.setColor(0x80000000);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        textOutline.setTypeface(Typeface.DEFAULT_BOLD);
        textOutline.setStyle(Paint.Style.STROKE);
        textOutline.setStrokeJoin(Paint.Join.ROUND);
        textOutline.setColor(0xB0000000);

        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (scaler.isInProgress()) return true;
                nudgeBy(-dx, -dy);
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                // Tap where the real sun is: move the computed sun there.
                if (sunVec != null && proj.project(sunVec[0], sunVec[1], sunVec[2], s)) {
                    nudgeBy(e.getX() - s[0], e.getY() - s[1]);
                }
                return true;
            }
        });
        scaler = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                fovScale = Math.max(0.6, Math.min(1.6, fovScale * d.getScaleFactor()));
                notifyNudge();
                return true;
            }
        });
    }

    private void nudgeBy(float dxPx, float dyPx) {
        float f = focal(getHeight());
        // A degree of azimuth spans less of the view the higher you look.
        double cosEl = Math.max(0.2, Math.cos(Math.toRadians(proj.viewElevation())));
        yaw += Math.toDegrees(dxPx / f) / cosEl;
        pitch -= Math.toDegrees(dyPx / f);
        yaw = Math.max(-45, Math.min(45, yaw));
        pitch = Math.max(-30, Math.min(30, pitch));
        notifyNudge();
    }

    private void notifyNudge() {
        if (nudgeListener != null) nudgeListener.onNudge(yaw, pitch, fovScale);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!nudgeMode) return false;
        scaler.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    public void setNudgeMode(boolean on, NudgeListener l) {
        nudgeMode = on;
        nudgeListener = l;
    }

    public void setOffsets(double yawDeg, double pitchDeg, double scale) {
        yaw = yawDeg;
        pitch = pitchDeg;
        fovScale = scale;
        invalidate();
    }

    public void setTracks(List<Track> t) {
        tracks.clear();
        tracks.addAll(t);
        invalidate();
    }

    public void setSun(double az, double alt) {
        sunVec = SunPath.enu(az, alt);
        sunAlt = alt;
        invalidate();
    }

    public void setDeclination(double d) {
        declination = d;
        invalidate();
    }

    public void setUse24h(boolean b) {
        use24h = b;
    }

    /** Focal length in view pixels for the un-scaled camera, or 0 if unknown. */
    public void setBaseFocal(float f) {
        baseFocal = f;
        invalidate();
    }

    public void setRotation(float[] r) {
        System.arraycopy(r, 0, rotation, 0, 9);
        hasOrientation = true;
        invalidate();
    }

    public boolean hasOrientation() {
        return hasOrientation;
    }

    /** Projector state after the last draw (for heading readouts). */
    public Projector projector() {
        return proj;
    }

    float focal(int h) {
        // Without camera data assume a typical 65 degree vertical field of view.
        float f = baseFocal > 0 ? baseFocal : (float) (h / 2.0 / Math.tan(Math.toRadians(32.5)));
        return (float) (f * fovScale);
    }

    /** Updates the projector for a canvas of the given size without drawing. */
    public void updateProjector(int w, int h) {
        proj.set(rotation, declination, yaw, pitch, focal(h), w / 2f, h / 2f);
    }

    @Override
    protected void onDraw(Canvas c) {
        drawOverlay(c, getWidth(), getHeight());
    }

    /** Draws everything; also used to draw onto snapshots. */
    public void drawOverlay(Canvas c, int w, int h) {
        updateProjector(w, h);
        float scale = Math.max(1f, Math.min(w, h) / (360 * dp)); // bigger strokes on hi-res snapshots
        float u = dp * scale;

        drawHorizon(c, w, h, u);
        for (Track t : tracks) drawTrackLine(c, t, u);
        // Today's marks first so its labels win where paths run close together.
        labelBoxes.clear();
        for (int i = tracks.size() - 1; i >= 0; i--) drawHourMarks(c, tracks.get(i), u);
        drawSun(c, w, h, u);
    }

    private void drawHorizon(Canvas c, int w, int h, float u) {
        path.reset();
        boolean open = false;
        for (int az = 0; az <= 360; az += 2) {
            float[] v = SunPath.enu(az, 0);
            proj.toCamera(v[0], v[1], v[2], cb);
            if (az > 0) open = addSegment(open);
            System.arraycopy(cb, 0, ca, 0, 3);
        }
        shadow.setStrokeWidth(3.5f * u);
        c.drawPath(path, shadow);
        line.setStrokeWidth(1.5f * u);
        line.setColor(0xD0FFFFFF);
        c.drawPath(path, line);

        // ticks every 15 degrees, labels every 45 degrees
        for (int az = 0; az < 360; az += 15) {
            float[] lo = SunPath.enu(az, 0);
            float[] hi = SunPath.enu(az, az % 45 == 0 ? 2.5 : 1.2);
            float[] p1 = new float[2], p2 = new float[2];
            if (!proj.project(lo[0], lo[1], lo[2], p1) || !proj.project(hi[0], hi[1], hi[2], p2)) continue;
            if (!onScreen(p1, w, h, 50 * u)) continue;
            line.setStrokeWidth((az % 45 == 0 ? 2f : 1.2f) * u);
            c.drawLine(p1[0], p1[1], p2[0], p2[1], line);
            if (az % 45 == 0) {
                String label = POINTS[az / 45];
                float size = (az % 90 == 0 ? 18 : 14) * u;
                drawLabel(c, label, p2[0], p2[1] - 4 * u, size, az == 0 ? 0xFFFF5252 : Color.WHITE, Paint.Align.CENTER);
            } else if (az % 30 == 0) {
                drawLabel(c, az + "°", p2[0], p2[1] - 3 * u, 10 * u, 0xC0FFFFFF, Paint.Align.CENTER);
            }
        }
    }

    private void drawTrackLine(Canvas c, Track t, float u) {
        path.reset();
        for (float[] seg : t.path.segments) {
            boolean open = false;
            for (int i = 0; i + 2 < seg.length; i += 3) {
                proj.toCamera(seg[i], seg[i + 1], seg[i + 2], cb);
                if (i > 0) open = addSegment(open);
                System.arraycopy(cb, 0, ca, 0, 3);
            }
        }
        float width = (t.primary ? 4f : 3f) * u;
        shadow.setStrokeWidth(width + 3 * u);
        c.drawPath(path, shadow);
        line.setStrokeWidth(width);
        line.setColor(t.color);
        c.drawPath(path, line);
    }

    private void drawHourMarks(Canvas c, Track t, float u) {
        float r = (t.primary ? 5f : 4f) * u;
        for (SunPath.HourMark m : t.path.hours) {
            if (!proj.project(m.x, m.y, m.z, s)) continue;
            fill.setColor(0xC0000000);
            c.drawCircle(s[0], s[1], r + 1.5f * u, fill);
            fill.setColor(t.color);
            c.drawCircle(s[0], s[1], r, fill);
            String label = hourLabel(m.hour);
            float size = (t.primary ? 13 : 11) * u;
            float lx = s[0] + r + 3 * u, ly = s[1] + 4.5f * u;
            text.setTextSize(size);
            android.graphics.RectF box = new android.graphics.RectF(s[0] - r, ly - size,
                    lx + text.measureText(label), ly + size * 0.3f);
            boolean clash = false;
            for (android.graphics.RectF b : labelBoxes) {
                if (android.graphics.RectF.intersects(b, box)) {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;
            labelBoxes.add(box);
            drawLabel(c, label, lx, ly, size, t.color, Paint.Align.LEFT);
        }
    }

    private void drawSun(Canvas c, int w, int h, float u) {
        if (sunVec == null) return;
        boolean visible = proj.project(sunVec[0], sunVec[1], sunVec[2], s) && onScreen(s, w, h, 0);
        boolean up = sunAlt > SolarCalc.RISE_SET_ALTITUDE;
        if (visible) {
            float r = 11 * u;
            if (up) {
                line.setColor(0xFFFFF59D);
                line.setStrokeWidth(2 * u);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
                    c.drawLine(s[0] + cs * (r + 4 * u), s[1] + sn * (r + 4 * u),
                            s[0] + cs * (r + 10 * u), s[1] + sn * (r + 10 * u), line);
                }
                fill.setColor(0xFFFFEB3B);
                c.drawCircle(s[0], s[1], r, fill);
                line.setColor(Color.WHITE);
                c.drawCircle(s[0], s[1], r, line);
            } else {
                line.setColor(0xC0FFEB3B);
                line.setStrokeWidth(2 * u);
                c.drawCircle(s[0], s[1], r, line);
            }
            drawLabel(c, getContext().getString(up ? R.string.sun_now : R.string.sun_below),
                    s[0], s[1] + r + 20 * u, 13 * u, 0xFFFFEB3B, Paint.Align.CENTER);
            return;
        }
        // Off screen: arrow at the edge pointing toward the sun.
        proj.toCamera(sunVec[0], sunVec[1], sunVec[2], cc);
        double dx = cc[0], dy = -cc[1];
        if (cc[2] > 0.01) {
            dx = cc[0] / cc[2];
            dy = -cc[1] / cc[2];
        }
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) return;
        dx /= len;
        dy /= len;
        float margin = 48 * u;
        float hw = w / 2f - margin, hh = h / 2f - margin * 2.2f;
        double k = Math.min(Math.abs(dx) > 1e-6 ? hw / Math.abs(dx) : 1e9, Math.abs(dy) > 1e-6 ? hh / Math.abs(dy) : 1e9);
        float ax = (float) (w / 2f + dx * k), ay = (float) (h / 2f + dy * k);
        float ang = (float) Math.toDegrees(Math.atan2(dy, dx));
        c.save();
        c.rotate(ang, ax, ay);
        path.reset();
        path.moveTo(ax + 16 * u, ay);
        path.lineTo(ax - 8 * u, ay - 12 * u);
        path.lineTo(ax - 3 * u, ay);
        path.lineTo(ax - 8 * u, ay + 12 * u);
        path.close();
        fill.setColor(0xC0000000);
        shadow.setStrokeWidth(4 * u);
        c.drawPath(path, shadow);
        fill.setColor(0xFFFFEB3B);
        c.drawPath(path, fill);
        c.restore();
        float lx = (float) (ax - dx * 30 * u), ly = (float) (ay - dy * 30 * u) + 5 * u;
        drawLabel(c, getContext().getString(R.string.sun), lx, ly, 13 * u, 0xFFFFEB3B, Paint.Align.CENTER);
    }

    /**
     * Adds the segment from {@link #ca} to {@link #cb} (camera coordinates) to
     * {@link #path}, clipped at the near plane. Returns whether the path is
     * still open at cb.
     */
    private boolean addSegment(boolean open) {
        boolean ina = ca[2] > Projector.NEAR, inb = cb[2] > Projector.NEAR;
        if (!ina && !inb) return false;
        float[] a = ca, b = cb;
        if (!ina || !inb) {
            float t = (Projector.NEAR - ca[2]) / (cb[2] - ca[2]);
            for (int i = 0; i < 3; i++) cc[i] = ca[i] + t * (cb[i] - ca[i]);
            cc[2] = Projector.NEAR;
            if (!ina) a = cc; else b = cc;
        }
        if (!open || !ina) {
            proj.toScreen(a, s);
            path.moveTo(s[0], s[1]);
        }
        proj.toScreen(b, s);
        path.lineTo(s[0], s[1]);
        return inb;
    }

    private String hourLabel(int h) {
        if (use24h) return Integer.toString(h);
        int h12 = h % 12 == 0 ? 12 : h % 12;
        return h12 + (h < 12 ? "am" : "pm");
    }

    private void drawLabel(Canvas c, String s, float x, float y, float size, int color, Paint.Align align) {
        text.setTextSize(size);
        text.setTextAlign(align);
        text.setColor(color);
        textOutline.setTextSize(size);
        textOutline.setTextAlign(align);
        textOutline.setStrokeWidth(size / 4.5f);
        c.drawText(s, x, y, textOutline);
        c.drawText(s, x, y, text);
    }

    private static boolean onScreen(float[] p, int w, int h, float pad) {
        return p[0] >= -pad && p[0] <= w + pad && p[1] >= -pad && p[1] <= h + pad;
    }
}
