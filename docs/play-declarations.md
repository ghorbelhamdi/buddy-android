# Buddy Code on Google Play: declarations and checklist

What to enter in Play Console for Buddy Code (`app.buddy.code`), in one place, so the forms, the privacy policy and the app say the same. The store texts and pictures are in `play/listing/en-US`. Nothing here is uploaded by the build.

## The app that lends the screen

This file, `docs/PRIVACY-CODE.md` and `docs/GUIDE-CODE.md` describe a Buddy Code that can connect to a separate app of the Buddy project, which lends it the phone's screen. They go online and into the forms together with the first release that can, not before:

- [ ] Releases before that one are built from the branch `buddy-code-before-pairing`, with that branch's texts.
- [ ] With that release: make the two public pages again (`python3 tools/site_pages.py <checkout of gh-pages>`, then commit and push that branch), and enter the Data safety answers below in Play Console.

The app shows that connection only when the other app is installed. Neither the app nor the store listing links to it.

## Before submitting

Everything marked TO FILL IN in `docs/PRIVACY-CODE.md` is still open, and `tools/site_pages.py` refuses to make the public pages until it is filled in.

- [x] Play Console: the app "Buddy Code" (`app.buddy.code`), free, default language en-US, category Productivity, automatic protection off.
- [x] The upload key is in the repository secrets `BUDDY_UPLOAD_KEYSTORE_BASE64` and `BUDDY_UPLOAD_KEYSTORE_PASSWORD` (2026-12-23), certificate SHA-256 CE:F6:2F:E6…59:80:8C.
- [x] App signing: a key made by Google, at the first upload (2026-12-23). Its certificates are in Buddy MCP's `Edition.PLAY_CERT` (Android 16 and lower), `PLAY_CERT_17` and `PLAY_CERT_17_PQ`.
- [x] Contact email for the listing and the privacy policy.
- [x] The report endpoint is set up (`report-endpoint/README.md`), and `Edition.REPORT_URL` has its address. Google Play asks for a way to report AI answers in the app, so don't submit without it.
- [x] The guide and the privacy policy are online (2026-12-23). After a change: `python3 tools/site_pages.py <checkout of gh-pages>`, then commit and push that branch.
- [x] Banner and 5 phone screenshots in the light theme, in `play/listing/en-US/images`: a coding chat with steps, the plans, a table, the model list, Python code. Still possible: the background browser, a schedule.
- [x] The videos for the microphone and special use, below (2026-12-23). They stay online for the reviewers.
- [x] The video for connected device, before the phone's 3.1.0 is sent for review.
- [x] The AAB from the workflow's `buddy-code-aab` artifact, uploaded by hand to internal testing, then to the closed test (2026-12-23). An update goes the same way, with a higher version code.

## Store listing

- Title, short and full description: `play/listing/en-US/*.txt`. Icon (512 × 512) and feature graphic (1024 × 500): `play/listing/en-US/images`.
- Website: https://github.com/ghorbelhamdi/buddy-android
- Privacy policy: https://ghorbelhamdi.github.io/buddy-android/code/privacy.html
- Contact email: buddy.android.app@gmail.com

## App content

| Form | Answer |
|---|---|
| Ads | No ads. The advertising ID isn't used |
| Sign-in details (App access) | Yes, parts are restricted: the watch app needs a paired phone. One set of instructions, "Phone and Wear OS app (no account needed)", the short text below (the form takes 500 characters). The box about full access is required. Testing on partner devices is off |
| Target audience | 18 and over. Not made for children |
| News, government, health | No to each. The app has no health features |
| Financial features | The app doesn't provide any financial features |
| Accessibility | The app has no AccessibilityService. An app that lends it the screen has its own, with its own explanation and consent, and isn't on Google Play |
| Permission forms | None needed: no SMS, call log, all-files, install, photo and video, background location, full-screen intent or VPN permission. `HIDE_OVERLAY_WINDOWS` needs no form: it keeps other apps' windows off Buddy Code's screens and its small approval card. `SCHEDULE_EXACT_ALARM` is asked for only with a scheduled message. `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is asked for only once there is a schedule, a scheduled message or a notification rule, which are task automation, or a watch the user added, which reaches the app over Bluetooth while the phone sleeps |
| AI-generated content | Yes: chats with AI agents of other companies. **Report** under each reply sends a report from inside the app |

### Instructions for the reviewer

> No account is needed. Open Buddy Code and follow the first-run guide. Choose OpenCode, which uses free models without signing in. The guide downloads a small Linux and OpenCode (a few hundred MB, please use Wi-Fi); this can take several minutes. Then tap New chat, pick OpenCode, type "What is the capital of Japan?" and send. To see a web page being used, turn on Settings → Background and automation → Background browser (300 MB) and ask "Open wikipedia.org and tell me today's featured article". To report an answer, tap the flag under the reply. Claude Code, Codex and the other agents need an account with their maker and work the same way.

**The watch app** (a second set, named "Wear OS app"):

> No account or password is needed. The watch app is a remote for Buddy Code on the phone and does nothing without it. You need a Wear OS watch paired over Bluetooth with a phone (Android 11 or newer, 64-bit ARM) that has Buddy Code 3.1.0 or newer. (1) Phone: open Buddy Code, follow the first-run guide and choose OpenCode, which is free and needs no account. Open a chat, tap the microphone and allow it (talking needs Android 13 or newer with this setup). (2) Phone: Settings, Tools and connections, Other devices, Add a watch. Allow Nearby devices and stay on this page; the try ends after 3 minutes. (3) Watch: open Buddy Code, tap the phone button, allow Nearby devices. (4) Both show the same 6 digits. Tap Approve on the phone and the check mark on the watch. (5) Watch: tap Buddy's face, allow the microphone, say "What is the capital of Japan?" and tap the check mark. The answer shows on the watch. If the phone can't turn speech into text, open a chat and tap a ready answer or use the keyboard. (6) Watch: Chats lists the chats on the phone, Controls has Stop all, Usage and Settings. The agent works on the phone, which shows a notification when it ends. Video of all steps: https://youtu.be/0Hov0iM4u7A

The same in under 500 characters with the link, if the form takes no more:

> No account needed. The watch is a remote for Buddy Code 3.1.0+ on a paired phone (use Android 13+). 1. Phone: set up OpenCode (free), open a chat, tap the mic, allow it. 2. Phone: Settings > Tools and connections > Other devices > Add a watch, stay there. 3. Watch: open Buddy Code, tap the phone button, allow Nearby devices. 4. Same 6 digits: Approve on the phone, check mark on the watch. 5. Watch: tap the face, allow the mic, ask a question, tap the check. Video: https://youtu.be/0Hov0iM4u7A

### Content rating (IARC)

Submitted on 2026-12-23. Category: all other app types. The questions cover what the app features or promotes, AI answers included, judged by its policies.

- Rating content inside the app package: no. Users talk to each other or share content: no. Online content (AI answers): yes.
- Violence: yes, in text and pictures; not gory, not only cartoon-like.
- Sexual content: yes, in text only, not in pictures.
- Language: minor profanities, moderate swearing and sexual swear words yes; discriminatory language no.
- Drugs: yes, in text and pictures.
- None of these is the app's purpose.
- Selling age-restricted things, sharing location with other users, buying digital goods, cash rewards or NFTs, web browser or search engine, news or education: no.

Result: ClassInd 16, ESRB Teen, PEGI parental guidance, USK 12, IARC 12+. Answer it again if a new feature changes one of these.

## Foreground services

Three types: microphone, special use and, from 3.1.0 on, connected device. Google Play checks each: its [help page](https://support.google.com/googleplay/android-developer/answer/13392821) wants a use, a description and a video for every type an app has in its manifest.

Saved in Play Console on 2026-12-23, for the versions before 3.1.0:
- Microphone: "Background audio input" and a video link, https://youtube.com/shorts/Zx5gMyGXPCA (unlisted). It stays as it is.
- Special use: "Other", a video link, https://youtube.com/shorts/9cDRBzIqNeA (unlisted), and a description that the one below replaces.

Keep both videos online: the review opens them.

Saved on 2026-12-27 with the phone's 3.1.0, whose manifest has the new type:

- [x] Special use: the video stays, and this is the description:

> Runs the user's AI agent in a Linux inside the app while there is work the user started or set up: tasks, waiting approvals, installs, downloads, backups, file copies, an open terminal, schedules, notification rules or connections. It starts at once, as the user waits for it. If interrupted, the work stops in the middle and a waiting approval is lost. The notification names the work, and the service stops when it ends.

- [x] Connected device: "Continuous Data Transfer to an External Device", the video described below, https://youtu.be/0Hov0iM4u7A (unlisted). Play Console asked for the link only, no description; this one is for a reviewer's question:

> Keeps this phone in reach of a watch the user added in the app (Settings > Tools and connections > Other devices > Add a watch). The watch connects over Bluetooth to send requests, stop a task and get chats and an agent's questions. If put off or interrupted, the watch can't connect, and requests and answers don't arrive. A notification says that the watch can connect. This use ends when the last watch is removed.

### Which type runs when

`CoreService` asks Android for the types that fit what it runs for (`ServiceTypes`, `tools/service-types-test.sh`), on Android 14 and newer:

| It runs for | Types |
|---|---|
| A watch that was added, with *Nearby devices* allowed | Connected device |
| The agents' work | Special use |
| Both | Both |
| A live voice call | Special use and microphone, and connected device with a watch |

Without *Nearby devices* a watch is no reason to run. While the user is adding a watch, the app is in front and needs no service. Android 13 and older don't check types: there it stays special use. Only Buddy Code's manifest has the new type; the full Buddy's is as it was.

### Special use

**What it is for:** Buddy Code runs an AI agent's programs on the phone, in a Linux inside the app. The service runs while there is work the user started or set up: an agent's task, an approval that waits for the user, installing an agent, downloading a model, a backup, a file copy, an open terminal, a schedule or notification rule at work, or a connection the user switched on (another device, SSH, Remote Control). The notification names the work, and it stops when the work ends.

**If it is put off or interrupted:** the running task or download ends in the middle, half-done work stays behind, and an approval the user should answer is lost.

**Video (about 40 seconds):**
1. Open Buddy Code, open a chat with an agent and Linux tools on. Send "Make a small web page about the moon".
2. Go to the home screen. Pull down the notifications: the notice names the chat and has Stop.
3. Wait for the end (cut the video if it takes long): the working notice goes. Open the chat: the reply is there.
4. Start a second task, pull down the notifications and tap **Stop**: the work ends and the notice goes.

### Connected device

**What it is for:** a watch the user added talks to the agents on this phone. It connects over Bluetooth when the user opens the app on the watch, and the phone has to be listening then, also with its screen off. The user starts it with **Add a watch**, and **Remove** ends it. The notification says "Your watch can connect".

**If it is put off or interrupted:** the watch says that the phone is out of reach. What the user says there isn't sent, and questions and answers don't get to the watch.

**Video (about a minute, phone and watch in one picture).** Google asks to see the user pairing and connecting the device inside the app, and then using it, and no system settings. Pair the two over Bluetooth and allow *Nearby devices* on both before it starts. `buddy-watch.apk` on the watch does:
1. Phone: **Settings → Tools and connections → Other devices → Add a watch**. Watch: open the app and tap the phone button.
2. Both show the same code. Tap **Approve** on the phone and the check mark on the watch.
3. Phone: go to the home screen and pull down the notifications: "Your watch can connect".
4. Watch: ask "What is the capital of Japan?". The answer shows on the watch.
5. Phone: **Remove** the watch. The notice goes.

### Microphone

**What it is for:** live voice, a spoken conversation with the user's agent, like a phone call. The user starts it with a button in an open chat. The microphone service starts at that moment, with the app in front, and lets the conversation go on while the user looks at something else. It ends with **End** in the chat or in the notification, or when the screen is locked. The microphone isn't used by a service at any other time.

**If it is put off or interrupted:** the agent stops hearing the user in the middle of the conversation.

**Video (about 30 seconds):**
1. In a chat with Codex signed in, tap **Live voice** and say something; the agent answers.
2. Go to the home screen and open another app. Speak again: the agent answers.
3. Pull down the notifications, show the live voice notice, tap **End**. The microphone sign in the status bar goes.

## Data safety

Play counts as "collected" what the app sends off the phone. Everything goes out encrypted, started by the user, to the AI service the user chose and, with Hindsight on, to the memory server whose address they entered; the exception is a report, which comes to the developer. The daily look for newer versions of installed agents (npm, GitHub) sends no user data. Data the user sends to a service of their choice by their own action isn't "shared" in the form's sense.

- Does the app collect or share data: **yes**, collects. Shared: **no**.
- Encrypted in transit: **yes**. (A model, speech or Hindsight server of the user's own on their network is their set-up; the policy says so.)
- Can users ask for deletion: **yes**, reports by email, and they are deleted after 90 days. Everything else is on the phone, and there are no accounts.

| Data type | Collected | Required or optional | Purpose | Where in the app |
|---|---|---|---|---|
| Messages → other in-app messages | Yes | Required | App functionality | What the user writes to an agent, with Hindsight on also the answers (optional, to the user's own server); the text of notifications for rules and the notifications tool (optional); messages that show on the screen while an agent uses it (optional, only with an app connected that lends the screen) |
| App activity → other user-generated content | Yes | Optional | App functionality; for reports also fraud prevention, security and compliance | Files of a project an agent works on; the text on the screen, only with an app connected that lends it; a report: the reason, a note, the start of the reply and, only if switched on, of the user's message |
| Location → precise and approximate | Yes | Optional | App functionality | The location tool, allowed on a card every time |
| Photos and videos → photos | Yes | Optional | App functionality | Photos the user attaches or takes for an agent; pictures of the screen, only with an app connected that lends it |
| Files and docs | Yes | Optional | App functionality | Files the user attaches or shares to the app |
| Audio → voice or sound recordings | Yes, processed for the moment | Optional | App functionality | Voice input with Claude or ChatGPT, also when the user talks on a watch; live voice |
| Calendar → calendar events | Yes | Optional | App functionality | The calendar tool |
| App activity → installed apps | Yes | Optional | App functionality | The tool that lists the apps on the phone |
| Web browsing → web browsing history | Yes | Optional | App functionality | Pages an agent opens and reads in the background browser |

**The watch app** is part of the same form. It has no internet permission. Chats, questions, words and sound go between the user's own watch and phone over Bluetooth, end-to-end encrypted with a key made when the watch is added, which the form doesn't count as collected. What the phone then sends to the AI service is in the rows above.

Not collected: name, email, address, phone number, payment details, contacts, SMS, call log, health, crash logs, diagnostics, device or advertising identifiers. **Report a bug on GitHub** in Check Buddy isn't collected by the app either: it shows its text (phone model, versions, failed checks), then opens GitHub in the browser, where the user submits it or not. The screen can show any of these, and other things the user has open. It is read only while an agent works on the user's task, only with an app connected that lends it, and the rows above cover it as text and as pictures. The small pictures of steps are kept on the phone only, which the form doesn't count as collected. The clipboard, read only after a card, has no type of its own in the form; the policy names it.

The rows must stay the same as `docs/PRIVACY-CODE.md`. Change both together, and `KEEP_DAYS` in `report-endpoint/worker.js` with the 90 days.

## Closed test

A new personal developer account needs a closed test with at least 12 testers who stay in it for 14 days in a row, before it can ask for production.

1. Internal testing first: the user's own phone. Read the pre-launch report and go through the phone checks for Buddy Code.
2. Closed testing, live since 2026-12-23: the testers are the members of https://groups.google.com/g/buddy-code-testers, who join at https://play.google.com/apps/testing/app.buddy.code, and their feedback goes to GitHub issues. At least 12 testers, better 25, as some leave. Ask each to install the app, set up OpenCode, send a few messages on different days and report one reply.
3. Wear OS, on a closed track of its own with the same testers group: Test and release → Advanced settings → Form factors → Add form factor → Wear OS, with square watch screenshots (384 × 384 or larger). The AAB is the workflow's `buddy-code-watch-aab`. First sent for review on 2026-12-27 (3.1.0, 1000612, track "Watch"). Send it alone: a watch app that is refused can hold back the phone's updates, until its release is taken out.
4. After 14 days: answer Play's questions about the test (how testers were found, what they said, what was changed), and ask for production.

## Device targeting

Only arm64-v8a phones with Android 11 or newer: it follows from the AAB. Language splits are off in it, so the app's own language choice has every language.

The watch app is a second AAB with the same id, only for Wear OS (`android.hardware.type.watch`), from Android 6 on; Google Play itself needs Wear OS 2. It has no native code. Its version code is the phone's plus 1,000,000 (`code-add` in `tools/editions.list`), so no code is used twice. That can't be lowered again once it is uploaded.
