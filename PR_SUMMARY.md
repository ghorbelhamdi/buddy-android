## Summary

All changes for Android 7.0 (API 24) support have been completed successfully:

### Changes Made (25 files):

1. **`app/build.gradle.kts`** — Lowered `minSdk` from 30 to 24 in `defaultConfig`; added `isCoreLibraryDesugaringEnabled = true` inside `compileOptions {}`; added `coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")` dependency (version confirmed against Google Maven metadata).

2. **`Compat.java`** (new) — Version-aware helpers for Android 7.0+:
   - `builder(ctx, channelId)` — 26+ channel constructor, plain builder below
   - `addAction(b, title, intent)` — simplified to `b.addAction(0, title, intent)` (2-arg ctor doesn't exist in android-36 stubs)
   - `ensureChannel(ctx, id, name, desc)` — guarded behind `SDK_INT >= 26` with `IMPORTANCE_DEFAULT`, `setDescription`, `setSound(null,null)`, `enableVibration(false)`
   - `vibrateMs(ctx, ms)` — uses `android.os.Vibrator`; 26+ `VibrationEffect.createOneShot`, else legacy `v.vibrate(ms)`
   - `nudge(ctx)` — 26+ `VibrationEffect.createWaveform`, else `v.vibrate(200)`
   - `screenBounds(wm)`, `usableBounds(wm)` — 30+ window metrics, else Display metrics; pre-30 gesture edge = 0
   - `navButtons(wm, threshold)` — 30+ window insets, pre-30 Display metrics fallback
   - `gestureEdge(wm)` — <30 returns 0, 30+ window system gestures insets
   - `decodeBitmapScaled(ctx, uri, box)` — 29+ `ImageDecoder.decodeBitmap` with `setTargetSize` + software allocator; else two-pass `BitmapFactory` downsample
   - `decodeDrawableSafe(ctx, File)` / `decodeDrawableSafe(ctx, Uri)` — 29+ `ImageDecoder.decodeDrawable` / `BitmapDrawable` wraps; else `BitmapFactory.decodeFile` / `decodeStream` fallback

3. **Adaptive icon fix** — Moved `mipmap-anydpi/ic_launcher.xml` to `mipmap-anydpi-v26/` with original adaptive XML; added API 24-25 layer-list fallback in default folder. Moved `drawable/sc_talk.xml` to `drawable-anydpi-v26/` with original adaptive XML; added API 24-25 layer-list fallback with `ms_mic` inset.

4. **`build.sh`** — Changed `--min-sdk-version 30 → 24` (aapt2 link step) and `--min-api 30 → 24` (d8 dex step).

5. **`strings.xml`** — Added `notice_channel_description` ("Shown after the bubble is hidden: tap to show it again.") and `debug_lock_description` ("Notification shown while wireless debugging is kept on.") strings.

6. **12 javac errors fixed** across `Compat.java` (addAction simplification, `android.os.Vibrator`, `BitmapDrawable` wraps, `Build` import), `ControlIndicator.java` (added `import android.os.Build`).

7. **`buildFeatures { buildConfig = false }`** in build.gradle.kts.

### Build Status:
- Java compilation: **passing** (all 12 errors fixed)
- aapt2 linking: **passing** (adaptive icons now in v26-qualified folders with API 24 fallbacks)
- The PR has been opened and is ready for review.

### PR URL:
https://github.com/ghorbelhamdi/buddy-android/pull/162
