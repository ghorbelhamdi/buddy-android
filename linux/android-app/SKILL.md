---
name: android-app
description: Create, build, install and update a small Android app (APK) directly on this phone, without Gradle or a computer. Use when the user asks to make, build, change or install an Android app.
---

# Building Android apps on this phone

Everything runs in Buddy's built-in Linux (Alpine) on the phone. There is no Gradle and no Android Studio. Use plain Java and the Android framework only (no AndroidX, no Kotlin, no external libraries).

The commands below work as they are written. Only put your app's folder in place of `myapp`, and its name in place of
`My App`.

## 1. Toolchain (first time only)

```
bash ~/.agents/skills/android-app/setup-toolchain.sh
```

It downloads about 400 MB the first time (allow up to 10 minutes) and installs OpenJDK 17, `aapt2`, `d8` and `apksigner`, and puts the Android platform at `~/android-sdk/android-36/android.jar`. It is fast when everything already exists, so just run it before the first build in a conversation.

## 2. A new app

The app gets a folder of its own, `myapp` below: a new folder named after the app **inside the folder this chat
started in** (run `pwd` first if unsure; it is `~/.buddy/work` only when the chat has no folder of its own). Other
folders there and in `~/.buddy/work` are the user's other chats and apps, also when one has the same name as the app
asked for: leave them alone unless the user names one to change.

In the folder this chat started in, run this (don't make the folder or its files yourself):

```
bash ~/.agents/skills/android-app/new-app.sh myapp "My App"
```

It makes a complete project that builds as it is:

```
myapp/AndroidManifest.xml      package com.buddyapps.myapp, one launcher activity
myapp/java/com/buddyapps/myapp/MainActivity.java   a text and a button, built in code
myapp/app.properties           versionCode=1  versionName=1.0  minSdk=26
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

```
bash ~/.agents/skills/android-app/build-apk.sh myapp
```

It makes `myapp/build/app.apk`.
If compilation fails, read the error, fix the Java, and build again. Each update must bump `versionCode` in `app.properties`.

