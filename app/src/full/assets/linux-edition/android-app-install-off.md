## 4. Install (the user does it)

Phone control is off, so you can't open Android's installer yourself: the user opens it from this chat.

1. Call the phone tool `save_to_downloads` with the APK's full path, `PROJECT/build/app.apk` written out in full (it
   starts with `/root/`), and the app's name with `.apk` as `name`. The chat shows the file under your reply.
2. Say what you built and ask the user to tap that file: Android's installer opens, and they tap Install or Update. The
   first time, Android asks them to allow installs from Buddy.
3. You can't see whether it is installed: don't say it is until they tell you.
