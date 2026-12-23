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
- [x] The two videos below (2026-12-23). They stay online for the reviewers.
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
| App access | All functions work without special access. Instructions for the reviewer below |
| Target audience | 18 and over. Not made for children |
| News, government, health | No to each. The app has no health features |
| Financial features | The app doesn't provide any financial features |
| Accessibility | The app has no AccessibilityService. An app that lends it the screen has its own, with its own explanation and consent, and isn't on Google Play |
| Permission forms | None needed: no SMS, call log, all-files, install, photo and video, background location, full-screen intent or VPN permission. `HIDE_OVERLAY_WINDOWS` needs no form: it keeps other apps' windows off a small approval card. `SCHEDULE_EXACT_ALARM` is asked for only with a scheduled message. `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is asked for only once there is a schedule or a notification rule, which are task automation |
| AI-generated content | Yes: chats with AI agents of other companies. **Report** under each reply sends a report from inside the app |

### Instructions for the reviewer

> No account is needed. Open Buddy Code and follow the first-run guide. Choose OpenCode, which uses free models without signing in. The guide downloads a small Linux and OpenCode (a few hundred MB, please use Wi-Fi); this can take several minutes. Then tap New chat, pick OpenCode, type "What is the capital of Japan?" and send. To see a web page being used, turn on Settings → Background and automation → Background browser (300 MB) and ask "Open wikipedia.org and tell me today's featured article". To report an answer, tap the flag under the reply. Claude Code, Codex and the other agents need an account with their maker and work the same way.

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

Saved in Play Console on 2026-12-23. The form takes less than the texts below:
- Microphone: "Background audio input" and a video link, https://youtube.com/shorts/Zx5gMyGXPCA (unlisted).
- Special use: "Other", a video link, https://youtube.com/shorts/9cDRBzIqNeA (unlisted), and this description:

> Runs the user's AI agent in a Linux inside the app while there is work the user started or set up: tasks, waiting approvals, installs, downloads, backups, file copies, an open terminal, schedules, notification rules or connections. It starts at once, as the user waits for it. If interrupted, the task or download stops in the middle and a waiting approval is lost. The notification names the work, and the service stops when the work ends. No other type fits.

Keep both videos online: the review opens them.

### Special use

**What it is for:** Buddy Code runs an AI agent's programs on the phone, in a Linux inside the app. The service runs while there is work the user started or set up: an agent's task, an approval that waits for the user, installing an agent, downloading a model, a backup, a file copy, an open terminal, a schedule or notification rule at work, or a connection the user switched on (another device, SSH, Remote Control). The notification names the work, and it stops when the work ends. No other foreground service type covers this: it isn't only a data transfer, and it has to answer the agent on the phone while it runs.

**If it is put off or interrupted:** the running task or download ends in the middle, half-done work stays behind, and an approval the user should answer is lost.

**Video (about 40 seconds):**
1. Open Buddy Code, open a chat with an agent and Linux tools on. Send "Make a small web page about the moon".
2. Go to the home screen. Pull down the notifications: the notice names the chat and has Stop.
3. Wait for the end (cut the video if it takes long): the working notice goes. Open the chat: the reply is there.
4. Start a second task, pull down the notifications and tap **Stop**: the work ends and the notice goes.

### Microphone

**What it is for:** live voice, a spoken conversation with the user's agent, like a phone call. The user starts it with a button in an open chat. The microphone service starts at that moment, with the app in front, and lets the conversation go on while the user looks at something else. It ends with **End** in the chat or in the notification, or when the screen is locked. The microphone isn't used by a service at any other time.

**If it is put off or interrupted:** the agent stops hearing the user in the middle of the conversation.

**Video (about 30 seconds):**
1. In a chat with Codex signed in, tap **Live voice** and say something; the agent answers.
2. Go to the home screen and open another app. Speak again: the agent answers.
3. Pull down the notifications, show the live voice notice, tap **End**. The microphone sign in the status bar goes.

## Data safety

Play counts as "collected" what the app sends off the phone. Everything goes out encrypted, started by the user, to the AI service the user chose; the exception is a report, which comes to the developer. The daily look for newer versions of installed agents (npm, GitHub) sends no user data. Data the user sends to a service of their choice by their own action isn't "shared" in the form's sense.

- Does the app collect or share data: **yes**, collects. Shared: **no**.
- Encrypted in transit: **yes**. (A model or speech server of the user's own on their network is their set-up; the policy says so.)
- Can users ask for deletion: **yes**, reports by email, and they are deleted after 90 days. Everything else is on the phone, and there are no accounts.

| Data type | Collected | Required or optional | Purpose | Where in the app |
|---|---|---|---|---|
| Messages → other in-app messages | Yes | Required | App functionality | What the user writes to an agent; the text of notifications for rules and the notifications tool (optional); messages that show on the screen while an agent uses it (optional, only with an app connected that lends the screen) |
| App activity → other user-generated content | Yes | Optional | App functionality; for reports also fraud prevention, security and compliance | Files of a project an agent works on; the text on the screen, only with an app connected that lends it; a report: the reason, a note, the start of the reply and, only if switched on, of the user's message |
| Location → precise and approximate | Yes | Optional | App functionality | The location tool, allowed on a card every time |
| Photos and videos → photos | Yes | Optional | App functionality | Photos the user attaches or takes for an agent; pictures of the screen, only with an app connected that lends it |
| Files and docs | Yes | Optional | App functionality | Files the user attaches or shares to the app |
| Audio → voice or sound recordings | Yes, processed for the moment | Optional | App functionality | Voice input with Claude or ChatGPT, live voice |
| Calendar → calendar events | Yes | Optional | App functionality | The calendar tool |
| App activity → installed apps | Yes | Optional | App functionality | The tool that lists the apps on the phone |
| Web browsing → web browsing history | Yes | Optional | App functionality | Pages an agent opens and reads in the background browser |

Not collected: name, email, address, phone number, payment details, contacts, SMS, call log, health, crash logs, diagnostics, device or advertising identifiers. **Report a bug on GitHub** in Check Buddy isn't collected by the app either: it shows its text (phone model, versions, failed checks), then opens GitHub in the browser, where the user submits it or not. The screen can show any of these, and other things the user has open. It is read only while an agent works on the user's task, only with an app connected that lends it, and the rows above cover it as text and as pictures. The small pictures of steps are kept on the phone only, which the form doesn't count as collected. The clipboard, read only after a card, has no type of its own in the form; the policy names it.

The rows must stay the same as `docs/PRIVACY-CODE.md`. Change both together, and `KEEP_DAYS` in `report-endpoint/worker.js` with the 90 days.

## Closed test

A new personal developer account needs a closed test with at least 12 testers who stay in it for 14 days in a row, before it can ask for production.

1. Internal testing first: the user's own phone. Read the pre-launch report and go through the phone checks for Buddy Code.
2. Closed testing, live since 2026-12-23: the testers are the members of https://groups.google.com/g/buddy-code-testers, who join at https://play.google.com/apps/testing/app.buddy.code, and their feedback goes to GitHub issues. At least 12 testers, better 25, as some leave. Ask each to install the app, set up OpenCode, send a few messages on different days and report one reply.
3. After 14 days: answer Play's questions about the test (how testers were found, what they said, what was changed), and ask for production.

## Device targeting

Only arm64-v8a phones with Android 11 or newer: it follows from the AAB. Language splits are off in it, so the app's own language choice has every language.
