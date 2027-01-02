# Buddy on your watch

**Buddy Watch** is a small app for your watch. Tap Buddy's face and say what you want, follow a chat while its agent works, stop it, and answer its questions, with the phone in your pocket. The agents run on the phone as before: the watch talks only to your own phone, over Bluetooth.

- [Before you start](#before-you-start)
- [Install it](#install-it): [with Buddy Code, from Google Play](#with-buddy-code-google-play), or [with Buddy, the APK](#with-buddy-the-apk)
- [Connect it](#connect-it)
- [What you can do from the watch](#what-you-can-do-from-the-watch)
- [What stays on the phone](#what-stays-on-the-phone)
- [Two switches for each watch](#two-switches-for-each-watch)
- [Privacy](#privacy)
- [Battery](#battery)
- [When it doesn't connect](#when-it-doesnt-connect)

## Before you start

| | |
|---|---|
| **Watch** | Wear OS (Android Wear, as it was first called) with Android 6 or newer. It was tried on two watches: a first Moto 360 with Android 6 and a Galaxy Watch 8 Classic, both with `buddy-watch.apk`. Any other is untested, and reports are welcome. Watches with another system can't run it |
| **Phone** | Buddy or Buddy Code 3.1.0 or newer, with **Add a watch** on its Other devices page. The watch must be paired with this phone over Bluetooth |
| **To install it** | With Buddy Code: Google Play on the watch. With Buddy: [adb](https://developer.android.com/tools/releases/platform-tools), version 30 or newer, on a computer or [on the phone itself](#without-a-computer) |

## Install it

Which one depends on the app on your phone:

| On your phone | On your watch |
|---|---|
| **Buddy**, from GitHub or F-Droid | `buddy-watch.apk` from GitHub: [with adb](#with-buddy-the-apk). It is called **Buddy** there |
| **Buddy Code**, from Google Play | **Buddy Code**, from Google Play: [as a tester](#with-buddy-code-google-play) |

They do the same. Keep only one of the two on the watch, unless you use both apps on the phone: each app on the phone knows only one app on a watch, and forgets the one before when you add another.

### With Buddy Code: Google Play

The watch app is in a closed test. The watch needs Google Play on it, so Wear OS 2 or newer.

1. Join the [testers group](https://groups.google.com/g/buddy-code-testers) with the Google account that the watch's Play Store uses.
2. Open the [test page](https://play.google.com/apps/testing/app.buddy.code) with that account and tap **Become a tester**. If you're in the test already, skip this.
3. Update Buddy Code on the phone to 3.1.0 or newer.
4. Install it in one of two ways:
   - **On the phone,** open [Buddy Code's page](https://play.google.com/store/apps/details?id=app.buddy.code) in the Play Store, tap the arrow next to the button and tick your watch.
   - **On the watch,** open **Play Store → Apps on your phone → Buddy Code** and tap **Install**.

Searching in the Play Store doesn't find it while it is in a closed test. It can take a while to show after you joined.

Updates come from Google Play. Now [connect it](#connect-it).

No Google Play on the watch? The APK below works with Buddy Code too.

### With Buddy: the APK

Download [`buddy-watch.apk`](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk) to the computer. Then, in the watch's **Settings → System → About** (on some watches **Settings → About**), tap **Build number** seven times, and in **Settings → Developer options**, turn on **ADB debugging**. On a Galaxy Watch, tap **Software version** five times instead, in **Settings → About watch → Software information**.

**Watches with Wi-Fi debugging.** The watch and the computer must be on the same Wi-Fi: join it in the watch's own settings first. While a watch is connected to its phone, it may turn its Wi-Fi off. If its Developer options have **Turn off automatic Wi-Fi**, turn that on.

1. On the watch, in Developer options, turn on **Wireless debugging**, allow it on this Wi-Fi, and tap **Pair new device**. It shows a code, an address and a port.
2. On the computer, run `adb pair` with that address and port, and type the code. Then go back to the Wireless debugging page on the watch: the port it shows there is a different one, for the other two commands.

```
adb pair ADDRESS:PAIRING_PORT
adb connect ADDRESS:PORT
adb -s ADDRESS:PORT install buddy-watch.apk
```

If the watch has **Debug over Wi-Fi** instead, there is no code: turn it on, start with `adb connect`, and allow the computer on the watch when it asks.

<a id="without-a-computer"></a>**Without a computer.** The phone can do the same, in [Termux](https://f-droid.org/packages/com.termux/), when it is on the watch's Wi-Fi. This way is untested. Get adb and the file there, then run the commands above:

```
pkg install android-tools
curl -LO https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk
```

**Old watches, over Bluetooth.** This needs a computer, and goes through the phone and its Wear OS app. Wear OS 3 and newer don't have it.

1. On the watch, in Developer options, also turn on **Debug over Bluetooth**.
2. On the phone, turn on **USB debugging** and connect it to the computer with a cable. In the Wear OS app's settings, turn on **Debugging over Bluetooth**.
3. On the computer, run this. Allow the computer on the watch when it asks:

```
adb forward tcp:4444 localabstract:/adb-hub
adb connect 127.0.0.1:4444
adb -s 127.0.0.1:4444 install buddy-watch.apk
```

Turn ADB debugging off again.

**To update the APK,** install the newer file the same way, with `install -r` in place of `install`. The connection and your settings stay. It can't look for updates itself.

**To change from the APK to Google Play,** or back, choose **Forget this phone** in the app's settings on the watch, uninstall it, install the other one and connect it again. Android sees two different apps.

## Connect it

1. **On the phone,** open Buddy or Buddy Code → **Settings → Tools and connections → Other devices** and tap **Add a watch**. Android may ask for *Nearby devices* and to turn on Bluetooth. You have three minutes, and leaving this page ends the try.
2. **On the watch,** open the app and tap the phone button. Newer watches then ask for *Nearby devices*. If the watch knows several phones, pick yours.
3. **Compare the code.** Each shows six digits, and they must be the same. If they differ, tap **Deny** on the phone.
4. **If they are the same,** tap **Approve** on the phone and the check mark (*Same code*) on the watch.

From then on the watch connects by itself when you open the app.

## What you can do from the watch

- **Talk:** tap Buddy's face for a new chat, or the microphone in a chat. The first time, allow the microphone. If Buddy on the phone has never used its own, tap the microphone in a chat there first and allow it. Tap the check mark when you're done: it listens for two minutes at most, and words that were cut off there wait for a tap on Send. The others show first and go by themselves after two seconds, unless you tap the round arrow (*Say it again*) or swipe the screen away. To send them with a tap instead, turn off **Send by itself** in the app's settings on the watch (**Controls → Settings**).
- **Type** with the watch's own keyboard, or tap a ready answer such as *Yes* or *Go on*. An old watch may have no keyboard: the button for it shows once you have installed one.
- **Follow a chat:** what its agent does now, its step and the time, then the answer. The list has up to 20 chats: those at work, then pinned and recent ones. A chat shows its last messages.
- **Stop** a chat, a team, or everything at once (**Controls → Stop all**).
- **Answer questions:** the watch vibrates and shows what is asked. Approve, deny, pick an answer, or say your own. When a question goes ahead by itself after a countdown, a tap makes it wait.
- **Start a chat your way** (**Chats → New chat**): with its agent, model, thinking, Linux tools and background mode. Under **More** in a chat you can change these and its approvals, make a team, and pin, archive or delete it. What your Buddy doesn't have isn't listed.
- **Controls:** switch notification rules, see how much of your plans is used, and open **Routines**. That lists the chats with a schedule, to run now or to switch on and off, and the phone's own routines, to run. Those work on the phone's screen, so it has to be unlocked, and the ones with blanks to fill in aren't listed.

A question that comes while the app is closed shows when you open it. When a task you started on the watch asks something or ends meanwhile, the phone posts a notification, which Wear OS shows on the wrist like your others. What only the phone may show stays there.

If your watch lets you choose its assistant app, you can pick Buddy: it then listens at once, and what it heard waits for your tap.

## What stays on the phone

- **Money.** For a question about paying, buying or ordering, and for a step in a bank or payment app that needs your OK, the watch says only *Finish on your phone*, not what it is about. Buddy goes by the app's name and by a list of words in English, German, French, Spanish, Portuguese and Italian: a question it doesn't recognize, say in another language, shows on the watch like any other.
- **Incognito chats.** They never show on the watch, nor does it say that one is asking something.
- **Signing in, and steps for your own hand.** You sign in to agents on the phone. When an agent needs you to do something on its screen, the watch says *Finish on your phone*.
- **Long approvals.** A step whose text is longer than 1,500 characters can be denied on the watch, but only approved on the phone.
- **Steps in other apps, in Buddy Code.** With Buddy MCP, a step on the phone's screen that needs your OK is approved on the phone.
- **Giving agents more.** When you make a chat ask less, turn on Linux tools or background mode for it, or switch on a schedule or a notification rule, the phone asks you first. Making it ask more, or switching these off, works at once.
- **Files and pictures.** Chats are text only on the watch.

## Two switches for each watch

Both are off at first, under the watch's name in **Other devices** on the phone.

- **Approve while the phone is locked.** With the phone locked you can still read, write, stop, deny and answer questions from the watch, but approving needs the phone unlocked. With this on, a yes on this watch also counts while the phone is locked, for steps that need no screen.
- **Show the phone's screen.** While an agent works, the phone button in its chat, or **Controls → Screen**, shows what it sees, one picture after the other, to look at only. Never while a money app or Buddy itself is in front, nor while a question waits that only the phone shows: the watch then says that there's no picture, and goes on when there is one again. Buddy Code doesn't have this switch.

## Privacy

- **What you say** goes from the watch to your phone over Bluetooth, only while the watch shows that it listens. On the phone it is turned into words by the voice engine you chose in **Settings → Voice**, as when you talk to the phone: Claude's and ChatGPT's dictation send the sound to that service, the phone's own recognizer is often Google's, and Parakeet, which Buddy Code doesn't have, keeps it on the phone. For a language that Claude's dictation or Parakeet doesn't know, Buddy uses the phone's recognizer.
- **No internet from the watch.** The app has no internet permission: Bluetooth to your phone is its only connection.
- **Its own key.** Each watch gets a key when you add it. The key is never sent, everything between the two is encrypted with it on top of Bluetooth, and both sides store it encrypted, outside backups.
- **On the watch** the app keeps the key, your phone's name and address, and its own settings. It saves none of your chats.
- **Set a lock on the watch.** While the watch is locked, Buddy there shows only its face, and nothing can be done with it. Without a lock, whoever holds the watch can use it.
- **Remove** a watch, for example a lost one, under **Other devices** on the phone: it's out at once. **Forget this phone**, in the app's settings on the watch, deletes the key there.

What you type goes through the watch's own keyboard, and **Read aloud** (off at first, in the app's settings on the watch) uses the watch's own voice. Those aren't part of Buddy.

The privacy policies: [Buddy](PRIVACY.md), [Buddy Code](PRIVACY-CODE.md).

## Battery

**On the watch,** the app is connected only while it's open and for up to a minute after. Otherwise nothing of it runs. Close the phone's screen there when you've seen enough: the pictures keep coming while the agent works, and the watch's display stays on for a minute after your last touch.

**On the phone,** let Buddy run without battery limits: if the Other devices page shows **Battery optimization**, tap **Fix**. Otherwise Android may stop Buddy while the phone sleeps, and the watch can't reach it. The phone stays awake while a task you started on the watch goes on. In Buddy Code, a notification stays while a watch is added.

## When it doesn't connect

| The watch says | What to do |
|---|---|
| Phone out of reach | Bring the phone closer, check that its Bluetooth is on and that Buddy may use *Nearby devices* (Android 12 and newer), unlock it and open Buddy there once. If it keeps happening, see [Battery](#battery). The small button opens the app's settings, where you can forget that phone |
| Your phone isn't ready | Tap **Add a watch** on the phone first, and stay on that page |
| Buddy didn't answer | Buddy or Buddy Code must be on the phone, 3.1.0 or newer. Tap **Add a watch** on the phone, then try again on the watch. If you have several phones, check that you picked the right one |
| No phone found | Pair the watch with the phone over Bluetooth first |
| Your phone doesn't know this watch | It was removed on the phone, or its key no longer fits. Connect it again |
| Bluetooth is off, Bluetooth isn't allowed | Turn it on or allow it, with the button below or in the watch's own settings |
| Update Buddy | The two apps are too far apart. Update both |
| This app belongs on your watch | It was installed on the phone. Remove it there and [install it](#install-it) on the watch |

**It connects, but doesn't understand you?** The watch says why. If the phone's voice engine can't hear the watch, pick another one in Buddy on the phone, under **Settings → Voice**: the phone's own recognizer can do it only from Android 13 on, and not on every phone.

**No Add a watch on the phone?** Update Buddy there. Something else, or a watch that isn't named here? Open an [issue](https://github.com/ghorbelhamdi/buddy-android/issues) with your watch's name, its Wear OS or Android version, and what worked. Good news helps too.
