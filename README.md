# Sun Path

A sun path viewer for Android, for checking shading at a site. Hold the phone up and the sun's path is drawn over the live camera view. No ads, no tracking, and no network access. The only permissions are the camera and location.

<img src="docs/screenshot.png" alt="Sun Path looking south in December, with today's path, the equinox path and hour marks over the camera view" width="300"> <img src="docs/snapshot.png" alt="A saved snapshot with the info band underneath" width="255">

<sub>Rendered off-device over a drawn test scene (no real camera), at 40° N on Dec 15 at 1 PM.</sub>

- **Today's path** across the sky, with the **sun's current position**. If the sun is out of view, an arrow at the edge points to it.
- The **summer solstice**, **winter solstice** and **equinox** (March/September) paths for comparison. In the southern hemisphere, summer and winter swap automatically.
- **A mark for every hour** on every path, labelled with the hour in the phone's local time (daylight saving time included, and 12/24-hour format follows the phone's setting).
- **Sunrise, sunset, solar noon and daylight** for today, plus the sun's current direction and height.
- **Snapshot** saves a photo with the paths drawn on it to *Pictures/SunPath*, with an info band underneath: date and time, location, sunrise/sunset, and the direction the camera was pointing.
- **GPS location** (the last fix is remembered, so the paths show straight away next time).
- **True north**: the compass reads magnetic north, so the app corrects it with the magnetic declination for your location (worked out on the phone from the World Magnetic Model). The declination is shown on screen.
- **Calibrate**: shows how to calibrate the compass (move the phone in a figure-8). The prompt also appears by itself when the phone reports poor compass accuracy.
- **Nudge**: if the paths don't line up with the real sun, tap Nudge and drag to move them, pinch to resize them, or just tap the real sun to snap the computed sun onto it. The adjustment is remembered. **Reset** clears it.

The camera shows its whole 4:3 frame (nothing cropped), so you see as much sky as the lens allows.

Sun positions use the NOAA solar equations (accurate to well under 0.1°, including atmospheric refraction). The overlay is only as good as the phone's compass, so for shading checks: calibrate first, keep away from cars and metal, and use Nudge to line the computed sun up with the real one.

## Install

1. On your phone, open the [latest release](https://github.com/solutions418/sun-path/releases/latest) and download `sun-path-*.apk`.
2. Open the downloaded file. Android will ask you to allow your browser (or Files app) to install unknown apps. Allow it for that app, then go back and tap **Install**.
3. If Google Play Protect warns that it doesn't recognise the app, choose **Install anyway**. It only says this because the app isn't from the Play Store.
4. On first launch, allow camera and location access.

Requires Android 10 or newer. Portrait only.

## Build from source

Needs JDK 17+ and the Android SDK (platform 36).

```
./gradlew testDebugUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. Release signing is read from
`~/.android-keys/sun-path.properties` (keys `storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Without that file the release APK is unsigned.

## License

GNU General Public License v3.0 or later. See [LICENSE](LICENSE).
