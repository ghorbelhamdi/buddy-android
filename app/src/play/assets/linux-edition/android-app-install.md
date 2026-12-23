## 4. Install (the user does it)

You can't install an app, and neither can Buddy: the user installs it from the phone's own files app.

1. Call the phone tool `save_to_downloads` with the APK's full path, `PROJECT/build/app.apk` written out in full (it
   starts with `/root/`), and the app's name with `.apk` as `name`. It goes to the phone's Downloads folder, in `Buddy`.
2. Say what you built, and how to install it: open the phone's own files app (it may be called Files or My Files), go to
   Downloads, then Buddy, and tap the APK there. Tapping it in Buddy doesn't install it. The first time, Android asks to
   allow that app to install apps.
3. You can't see whether it is installed: don't say it is until they tell you. A newer version goes over the old one the
   same way, as long as `versionCode` went up.
