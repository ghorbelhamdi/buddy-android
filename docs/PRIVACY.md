# Buddy privacy policy

*Last updated: 2 January 2027*

Buddy is an open-source Android app (Apache 2.0) by Hamdi Ghorbel. It lets an AI agent of your choice (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral Vibe, Muse Code or Hermes) use your phone's apps for you. This policy is for the Buddy app from GitHub and F-Droid (`app.buddy.assistant`). It explains what data Buddy handles. The source code is public at https://github.com/ghorbelhamdi/buddy-android, so every statement here can be checked.

## Buddy has no servers

Buddy doesn't run any servers or analytics. It doesn't collect, store, sell or share your data with us or with advertisers, and it shows no ads.

## Accessibility service

Buddy uses Android's AccessibilityService API so the agent can carry out what you ask: it reads what's on the screen and taps, types and scrolls in other apps, and it shows the floating bubble. Buddy explains this and asks for your agreement in the app before you turn the service on.

- The screen content is read for an agent only while it works on a request you made.
- That content, which can include personal information shown on screen (such as messages, names, addresses or order details), is sent to the AI service of the agent you chose, only to carry out your request (see below).
- You can also look at the phone's screen yourself, on a watch or in a browser you paired, while the switch for that is on (Settings → Other devices). The pictures go only to that device, and none are sent while a money app is in front.
- Before anything that sends, posts, buys or deletes, Buddy shows the action and waits for your approval.
- You can turn the service off at any time in Android's accessibility settings.

## Notification access

Notification access is optional. Buddy reads notifications only if you give it that access in Android's settings; Buddy explains this and asks for your agreement in the app first.

- **Notification rules:** Buddy checks each new notification against your rules on your phone. Notifications that no rule matches are ignored right away: they are not stored and not sent anywhere. (A call's notification pauses an agent that is using the phone; for that only its category is looked at.)
- When a notification matches a rule, its app name, sender and text are sent to the agent you picked for that rule (and so to that agent's AI service, see below), together with your instruction, to carry out the rule.
- **The notifications tool:** an agent can read the notifications that show at that moment, for example when you ask what came in. Their app name, sender and text then go to that agent's AI service.
- Buddy can answer through a notification's Reply button. It asks for your approval first, unless you gave the rule a countdown, in which case the reply is sent when the countdown ends unless you stop it, or "Don't ask". Before such a reply goes out without you, the rule, the notification and the reply are checked by a second AI (Claude Code or Codex, under your account).
- The access also lets Buddy see what is playing, to control it and to pause it while a reply is read aloud.
- The rule's chat and a short activity list (time, app, sender and what was done) are kept on your phone.
- You can pause or delete rules in the app, and remove the access in Android's settings at any time.

**Reply from notifications** is a switch of its own, off unless you turn it on, and needs no notification access. A chat's notifications then have a Reply button, and what is written there goes to that chat's agent (and its AI service) like a message you type in Buddy. Android lets every app that has notification access press such a button, so while the switch is on, such an app can write to Buddy too. A paired watch shows a phone's notifications, with the end of an answer in them, through the watch's own app. Incognito chats' notifications carry no text and have no Reply.

## Data sent to the AI service you choose

The agent runs inside the app and talks directly to its own provider. What you type or say, the attachments you add, the screen content the agent reads, what the other phone tools return (see below), and the notifications your rules pass on are sent to:

- **Claude Code:** Anthropic, under your Claude account. See https://www.anthropic.com/legal/privacy
- **Codex:** OpenAI, under your ChatGPT account. See https://openai.com/policies/privacy-policy
- **OpenCode:** the provider of the model you pick (by default OpenCode's free models; with your OpenCode account or OpenCode Go key, OpenCode's own service under that account or key). Signed in to an OpenCode account, OpenCode also loads that account's organization settings (instructions, skills, tools) from OpenCode Console, and its web search tool sends search queries there. The Go key and the account's sign-in are kept by OpenCode inside the app's Linux environment, not in backups. See https://opencode.ai
- **Antigravity:** Google, under your Google account. See https://policies.google.com/privacy
- **Grok:** xAI, under your Grok account. See https://x.ai/legal/privacy-policy
- **Copilot:** GitHub, under your GitHub account. See https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement
- **Pi:** the provider you connect to it (for example Anthropic, OpenAI or GitHub), under that account or API key. See that provider's policy, and https://pi.dev
- **Mistral Vibe:** Mistral AI, under your Mistral account or key. See https://legal.mistral.ai/terms/privacy-policy
- **Muse Code:** Meta, under your Meta account or key. See https://www.facebook.com/privacy/policy
- **Hermes:** the provider you connect to it (ChatGPT, Claude or a service you added), under that account or key. See that provider's policy.

With the **memory** skill on (off until you turn it on), the main note of what you asked to remember goes with your messages to the service of the chat's agent, and a topic note when the agent opens it. Not in incognito chats. The notes are files in Buddy's workspace; you can delete them there.

With **Hindsight** on (Settings → Memory, off until you turn it on), your messages, and with **Save as you chat** the answers, go to the Hindsight server whose address you entered, with its key if you gave one. What that server remembers about your message then goes with it to the service of the chat's agent. Never from incognito chats, notification rules or scheduled messages. Lines that look like passwords, keys, codes or card numbers are left out. What can't be sent yet waits on your phone. What the server keeps, and which services it uses itself, is up to that server; deleting a chat in Buddy doesn't delete it there.

With **Dream** on (off until you turn it on), a model on your phone reads the messages you wrote, at night, and keeps some of them in the memory skill's notes or on your Hindsight server. Nothing goes anywhere else for it.

You sign in with these services yourself; Buddy never sees your passwords. Their own privacy policies apply to what they receive. A service or model server you add yourself gets the same data in place of the agent's own.

## Other phone tools

Agents can also use these, when a task needs them; each can be switched off in Settings. What they return goes to the agent's AI service.

- **Location:** after you allow it, every time. The agent gets the coordinates, the accuracy and the address, which your phone's own address service looks up.
- **Calendar:** your events, once you give Buddy calendar access.
- **Clipboard:** after you allow it, every time, also when an agent taps Paste in an app. Only what the agent itself just copied in an app you set to Trust is read without asking.
- **Photos and files:** what you attach or photograph for an agent.
- **Calls and text messages:** off until you turn them on, and only with background mode set up.
- **Background browser:** optional. Websites see it as any browser, the agent reads the pages, and its sign-ins stay in the app until you wipe them.
- **The phone:** battery, network, storage, and the names of the installed apps.

## Voice

If you use the microphone, your voice is turned into text by the engine you choose in Settings: your phone's speech recognizer, Parakeet (on your phone itself: the audio never leaves it), Claude's dictation (Anthropic) or ChatGPT's (OpenAI). Live voice sends the conversation's sound to OpenAI, under your ChatGPT account. Replies read aloud use the phone's voice, ChatGPT's voices (OpenAI), the voices of your ElevenLabs account (the text then goes to ElevenLabs, see https://elevenlabs.io/privacy-policy) or a speech server you set up yourself: the text then goes to the address you entered, with the key if you gave one. A server of your own on your network may not use encryption; that is up to how you set it up.

## Data stored on your phone

Your chats, settings, sign-ins and the agent's files are stored only in Buddy's private storage on your phone. Uninstalling Buddy deletes them. You can delete a chat at any time in the app.

## Downloads

To set up an agent, Buddy downloads a small Linux system from Alpine Linux (dl-cdn.alpinelinux.org) and the agent from its official source (Anthropic, OpenAI, Google, xAI, Meta, GitHub, PyPI or npm); for Antigravity also a system library from Debian (deb.debian.org or snapshot.debian.org). When you download a model on this phone (one of Buddy's list, or your own with its link) or Parakeet for voice input, Buddy fetches it from Hugging Face (huggingface.co; if you chose a download server in mainland China, one of Buddy's list and Parakeet from ModelScope, modelscope.cn and modelscope.ai, where it has the same files) and the program that runs it from GitHub (llama.cpp's or sherpa-onnx's release). These downloads don't include any of your personal data. The version of Buddy from GitHub also asks GitHub (api.github.com) about once a day whether a newer version is out; F-Droid updates its version itself. About once a day, on a network that isn't metered, Buddy also asks npm (registry.npmjs.org) and GitHub (github.com) for the newest version of some of the agents you installed, to tell you about updates. They see your IP address and which agent is asked about.

## Permissions

Every permission Buddy asks for, why, and what happens without it:

- **Accessibility service:** described above. Buddy's core: without it, agents can't see or use the screen.
- **Microphone (`RECORD_AUDIO`):** only when you tap the mic, start live voice, or talk on a watch you added. The watch uses its own microphone, but the phone's speech recognizer needs this permission for that sound too. A recognizer that can't take the watch's sound may open the phone's microphone instead: Buddy ends that after about two seconds, and after the second time no longer uses it for a watch. Without the permission, you type instead. A live voice call goes on while you use another app (`FOREGROUND_SERVICE_MICROPHONE`), with a notification that ends it.
- **Audio settings (`MODIFY_AUDIO_SETTINGS`):** voice input and live voice record through Android's WebView (WebRTC), which needs it to set up the microphone. Buddy doesn't change your volume or sound settings.
- **Notifications (`POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`):** task status, approvals while the phone is locked, and on Android 16 the "Buddy is using your phone" chip in the status bar. Without them, you only see these in the app and the bubble.
- **Keeping other windows off (`HIDE_OVERLAY_WINDOWS`, Android 12 and newer):** no other app's floating window can cover Buddy's own screens, so nothing hides what an approval says. Android gives it without asking.
- **Vibration (`VIBRATE`):** a short buzz when an approval card or a reply arrives.
- **Notification access:** described above. Without it, rules don't run, agents can't read notifications, and Buddy can't see what is playing.
- **Keep awake (`WAKE_LOCK`):** while a notification rule's or a scheduled task's run works, so it can finish with the screen off, and while a watch you added is in touch with Buddy or a task you started on it works.
- **Battery optimization exemption (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`):** lets the setup screen ask Android not to stop Buddy in the background. If you say no, Android may stop it, and rules or scheduled tasks may run late or not at all, and a watch may not reach Buddy.
- **Exact alarms and start at boot (`SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`):** scheduled tasks run on time, and are set again after a restart. Without exact alarms they run a few minutes late.
- **Install apps (`REQUEST_INSTALL_PACKAGES`, GitHub version only):** installing a Buddy update when you tap Update, and an app an agent built when you ask it to. Android's installer asks you each time. Without it, you install those yourself.
- **Location (`ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`):** the location tool, described above, and starting a scheduled task on a Wi-Fi network you name, as Android shows network names only with it. Never in the background for agents. Without it, neither works.
- **Calendar (`READ_CALENDAR`):** reading your events when an agent needs them. Without it, agents can't.
- **Bluetooth (`BLUETOOTH_CONNECT`, and `BLUETOOTH` up to Android 11):** starting a scheduled task when a device you pick connects, and reaching a watch you added in Settings → Other devices. The watch then gets your chats (never incognito ones) and Buddy's questions, and sends what you write or say there: the sound from its microphone goes to your phone, and there to the voice engine you chose (see Voice). If you switch it on for a watch, it also gets pictures of the phone's screen while you look at it there. All of this goes directly between the two, encrypted. The phone keeps the watch's name, its Bluetooth address, when it was last in touch and a key for it until you remove it. Without the permission, neither works.
- **Wi-Fi state (`ACCESS_WIFI_STATE`):** offering the network you are on for a scheduled task.
- **Alarms (`SET_ALARM`):** setting an alarm or a timer in your clock app when you ask for one.
- **Foreground service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`):** keeps running tasks and approvals going while you use other apps, with a notification.
- **Secure settings (`WRITE_SECURE_SETTINGS`):** Android gives this only through background mode's own set-up. Buddy uses it to switch Wireless debugging and its own accessibility service back on.
- **Internet and network state (`INTERNET`, `ACCESS_NETWORK_STATE`):** to reach the AI service you chose and the downloads above.
- **Seeing installed apps (`<queries>` for launchable apps):** so agents can open apps by name. Buddy doesn't send the list anywhere except to the AI you chose, when an agent asks for it.

## Children

Buddy is not directed at children under 13.

## Changes and contact

Changes to this policy are published in this file, with their history in the repository. Questions: open an issue at https://github.com/ghorbelhamdi/buddy-android/issues or email duoboard.support@gmail.com.
