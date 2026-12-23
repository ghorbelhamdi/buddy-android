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
