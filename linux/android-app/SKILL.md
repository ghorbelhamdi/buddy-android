---
name: android-app
description: Create, build, install and update a small Android app (APK) directly on this phone, without Gradle or a computer. Use when the user asks to make, build, change or install an Android app.
---

# Building Android apps on this phone

Everything runs in Buddy's built-in Linux (Alpine) on the phone. There is no Gradle and no Android Studio. Use plain Java and the Android framework only (no AndroidX, no Kotlin, no external libraries).

The scripts live next to this file. `SKILL_DIR` below means this skill's folder:
`$HOME/.agents/skills/android-app`.

## 1. Toolchain (first time only)

Run `bash $SKILL_DIR/setup-toolchain.sh` (downloads about 400 MB the first time; allow up to 10 minutes). It installs OpenJDK 17, `aapt2`, `d8` and `apksigner`, and puts the Android platform at `~/android-sdk/android-36/android.jar`. It is fast when everything already exists, so just run it before the first build in a conversation.

## 2. A new app

The app gets a folder of its own, `PROJECT` below: a new folder named after the app **inside the folder this chat
started in** (run `pwd` first if unsure; it is `~/.buddy/work` only when the chat has no folder of its own). Other
folders there and in `~/.buddy/work` are the user's other chats and apps, also when one has the same name as the app
asked for: leave them alone unless the user names one to change.

Run `bash $SKILL_DIR/new-app.sh PROJECT "<App name>"`. It makes a complete project that builds as it is:

```
AndroidManifest.xml      package com.buddyapps.<appname>, one launcher activity
java/com/buddyapps/<appname>/MainActivity.java   a text and a button, built in code
app.properties           versionCode=1  versionName=1.0  minSdk=26
```

Then read `MainActivity.java` once and change it into the app the user asked for. That file and this page are all
you need: do not look into other apps or folders for examples.

Rules that avoid the usual failures:
- Keep the package name the script chose (it starts with `com.buddyapps.` so it never clashes with a real app).
- Build the UI in Java code (LinearLayout, Button, TextView, EditText…), as the template does: it avoids XML layout errors.
- Plain Java and the Android framework only. Java 8 syntax is fine (lambdas OK). Don't use `R.layout` or `R.id` unless you created them under `res/`.
- More screens or files are optional: most small apps fit in `MainActivity.java`.
- To change an app that already exists, edit its files in its own folder: don't run the script again.

## 3. Build

`bash $SKILL_DIR/build-apk.sh PROJECT` produces `PROJECT/build/app.apk`.
If compilation fails, read the error, fix the Java, and build again. Each update must bump `versionCode` in `app.properties`.

## 4. Install (the user taps the final button)

Android's installer and Play Protect dialogs ignore taps from accessibility apps, so you can open
the installer but **the user has to tap Install/Update and confirm (often with a fingerprint)**.

1. Call the phone tool `install_apk` with the APK's full path, `PROJECT/build/app.apk` written out in full (it starts with `/root/`).
   Buddy opens Android's installer for it.
2. If it says Buddy isn't allowed to install apps yet, Android's settings page is open: ask the user to turn on
   **Allow from this source** for Buddy, wait for them to say so, then call `install_apk` again. Don't change that
   setting yourself.
3. Call `wait_for_install` with the package name (and `min_version_code` for an update). It tells the user
   "Tap Install/Update, then confirm", vibrates, and returns as soon as the app is installed. Do not tap
   Install yourself, never claim you did, and never write your own shell loop to wait.
4. If it says the installer is no longer on screen, call `install_apk` once more and then `wait_for_install`.
   If it times out, ask the user whether they want to install it.
5. Open the new app with `open_app` and `read_screen` to check it works, then report what you built,
   including that the user confirmed the install.
