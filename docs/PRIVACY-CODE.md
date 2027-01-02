# Buddy Code privacy policy

*Last updated: 2 January 2027*

Buddy Code is an open-source Android app (Apache 2.0) by Hamdi Ghorbel, on Google Play as `app.buddy.code`. In the app it is called Buddy. It runs AI agents of your choice in chats on your phone. This policy says what data it handles, where that data goes and why. The source code is public at https://github.com/ghorbelhamdi/buddy-android, so every statement here can be checked.

## In short

- What you write to an agent, and what the agent reads for you, goes from your phone to the AI service you chose. It doesn't pass through us.
- We get only what you send us yourself: with **Report** under a reply, or as a bug report on GitHub, which is public.
- There are no ads, no analytics, no advertising ID and no Buddy account. We don't sell data.

## Data sent to the AI service you choose

The agents run inside the app, in a small Linux, and talk to their own service, encrypted (HTTPS). What you type or say, the files and photos you attach, what tools return to the agent (see below) and the notifications your rules pass on are sent to:

- **Claude Code:** Anthropic, under your Claude account. https://www.anthropic.com/legal/privacy
- **Codex:** OpenAI, under your ChatGPT account. https://openai.com/policies/privacy-policy
- **OpenCode:** the provider of the model you pick; by default OpenCode's free models, which need no account. With an OpenCode account, OpenCode also loads that account's settings, and its web search sends search queries to OpenCode. https://opencode.ai/legal/privacy-policy
- **Antigravity:** Google, under your Google account. https://policies.google.com/privacy
- **Grok:** xAI, under your Grok account. https://x.ai/legal/privacy-policy
- **Copilot:** GitHub, under your GitHub account. https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement
- **Pi:** the provider you connect to it, under that account or key. That provider's policy applies.
- **Mistral Vibe:** Mistral AI, under your Mistral account or key. https://legal.mistral.ai/terms/privacy-policy
- **Muse Code:** Meta, under your Meta account or key. https://www.facebook.com/privacy/policy
- **Hermes:** the provider you connect to it (ChatGPT, Claude or a service you added), under that account or key.

You can also connect other services with a key (for example OpenRouter, https://openrouter.ai/privacy) or a model server of your own. Then the same data goes there. A server of your own on your network may not use encryption; that is up to how you set it up.

You sign in to these services on their own pages. Buddy never sees your passwords. The sign-ins stay in the app's private storage on your phone. What the services do with what they receive, how long they keep it and whether they learn from it is in their policies and in your settings there. The agents are programs by those companies, and some send their maker usage or error data of their own under the same policies.

Buddy sends a few small extra requests of its own:

- a new chat's first message, once, to give the chat a short name (Claude Code and Codex chats only, not incognito ones);
- for a notification rule that may answer without you, the rule, the notification and the reply, to Claude Code or Codex, which checks the reply first;
- with an app that lends the phone's screen connected (see below), and only for apps you set to **Smart** there: your request, the step and the text on the screen, to Claude Code or Codex, which checks the step first.

## What agents can read, and when

Agents get data from your phone only through the tools below. Each has a switch in Settings → Tools and connections → Tools. What a tool returns goes to the agent, and so to its AI service.

- **Notifications:** optional, and only after you agree in the app and give Buddy Code notification access in Android's settings.
  - *Notification rules:* Buddy compares each new notification with your rules on the phone. One that matches goes to the agent you picked for the rule, with the app's name, the sender, the text and your instruction. Others are ignored: not stored and not sent.
  - *The notifications tool:* an agent can read the notifications that show now, for example when you ask what came in: app, sender and text.
  - *Answering:* an agent can answer through a notification's Reply button. You approve it first, unless you gave the rule a countdown or "Don't ask".
  - *Reply from notifications:* a switch of its own, off unless you turn it on, which needs no notification access. A chat's notifications then have a Reply button, and what is written there goes to that chat's agent like a message you type. Android lets every app with notification access press such a button, so while the switch is on, such an app can write to Buddy too. A paired watch shows the phone's notifications, with the end of an answer in them, through the watch's own app. Incognito chats' notifications carry no text and have no Reply.
  - The access also lets Buddy see what is playing, to control it and to pause it while a reply is read aloud.
- **Location:** only when an agent asks for it, only while Buddy Code is open, and only after you allow it on a card, every time. The agent gets the coordinates, the accuracy and the address, which your phone's own address service looks up. Location access is also needed to start a scheduled message on a Wi-Fi network you name, as Android shows network names only with it. The chat's agent can be told that network's name, as part of its schedule.
- **Calendar:** an agent can read events (title, time, place and which calendar) once you allow it. To add one, it opens your calendar app with the event filled in, and you save it.
- **Photos and files:** only what you attach, share to Buddy, or photograph when an agent asks you to. Buddy can't read your photo library or your other files.
- **Clipboard:** read only after you allow it on a card, every time. Agents can also put a text on it.
- **The phone:** battery, network, storage, time, and the names of the installed apps, when an agent asks.
- **Background browser:** optional. A web browser (Chromium) inside the app, which agents use and you can watch. The websites it opens see it as they see any browser, and get what is typed there. The agent reads the pages. Its cookies and sign-ins stay in the app until you tap **Wipe browser data**. Agents never type passwords, one-time codes or payment details.
- **The phone's screen:** optional. Buddy Code can't read your screen itself. A separate app from the Buddy project can lend it the screen, once you connect the two and confirm it in that app with your fingerprint or PIN. Then, while an agent works on a task that needs it:
  - *What is read:* the text, buttons and fields of the apps on the screen, and pictures of it. That can include personal information that shows there, such as messages, names, addresses or order details.
  - *Where it goes:* from that app to Buddy Code, on the phone, and from there to the agent and its AI service, like everything else a tool returns.
  - *What stays:* what the agent read is in the chat's steps. Buddy Code also keeps a small picture of the screen after a step, for a chat's last 3 runs, only on the phone. They are deleted with the chat, and there are none for incognito chats.
  - *Who can use it:* the agents in Buddy Code, and with them every program that runs in its Linux. Agents in your own terminals and on your computers get the screen only if you turn on **Let other terminals use the phone screen**. **Remove pairing** ends the connection.
- **Your own MCP servers and computers:** if you add any, agents send them what the task needs.

## Voice

The microphone is used only after you tap the mic, start live voice, or open Buddy with the assistant gesture, a headset's button or **Talk**. When you talk on a watch you added, the sound comes from the watch's own microphone. Only if the phone's speech recognizer can't take that sound, it may open the phone's microphone instead: Buddy ends that after about two seconds, and after the second time no longer uses it for a watch.

- **Voice input** goes to the engine you pick in Settings: your phone's speech recognizer (often Google's, under its own policy), Claude's dictation (Anthropic) or ChatGPT's (OpenAI).
- **Live voice** sends the conversation's sound to OpenAI, under your ChatGPT account, and plays ChatGPT's voice. It can go on while you use another app, with a notification that ends it.
- **Reading replies aloud:** in the phone's own voice, in ChatGPT's voices (the text goes to OpenAI), in a voice of your ElevenLabs account (the text goes to ElevenLabs, https://elevenlabs.io/privacy-policy), or through a speech server you set up yourself (the text goes to the address you entered, with the key if you gave one). A server of your own on your network may not use encryption; that is up to how you set it up.

Buddy doesn't keep recordings.

## Reports you send us

Under each reply is **Report**. When you send one, we get:

- the reason you picked and the note you may add;
- the start of the reply (at most 4 KB);
- the names of the agent and the model, and Buddy Code's version;
- the start of your message (at most 4 KB), only if you switch that on.

A report has no name, account or device identifier in it. It is sent over HTTPS and stored privately with Cloudflare (Workers and Workers KV), which runs the server for us. That server sees your IP address, as any server does, uses it to limit how many reports come from one place, and doesn't store it. For the day's count it keeps a code made from the address and a random number, which is deleted when the day ends (UTC) and isn't linked to the report. We read reports to find harmful answers and to improve how Buddy Code guards against them. We don't share them.

Reports are deleted after 90 days. To have one deleted earlier, write to the address at the end, with about when you sent it and a few words of the reply.

A report that can't be sent waits in the app and goes out later. One from an incognito chat is never written to storage.

**Bug reports** are separate. **Report a bug on GitHub** in Settings → Check Buddy first shows you what goes in: the phone's model and Android version, Buddy Code's version, the default agent, the installed agents with their versions and whether they are signed in, and the checks that failed. No chats or notifications are in it. If you go on, your browser opens a new issue on our GitHub page with this filled in, so GitHub gets it then. We get it only once you submit the issue there, under your GitHub account. You can change it first. An issue is public, and stays until it is deleted on GitHub.

## Other devices, Tailscale and terminals

These are all off until you turn them on.

- **Other devices** shows your chats in a browser on a device you pair. The data goes from your phone to that device over Tailscale, a private network you set up yourself (https://tailscale.com/privacy-policy), not through us.
- **A watch** you add gets your chats (never incognito ones) and Buddy's questions, and sends what you write or say there. The sound from its microphone goes to your phone, and there to the engine you picked (see Voice). All of this goes directly between the two over Bluetooth, encrypted. The phone keeps the watch's name, its Bluetooth address, when it was last in touch and a key for it until you remove it.
- **The app on the watch**, a small one of its own, has no internet permission: Bluetooth to your phone is its only connection. On the watch it keeps the key, your phone's name and Bluetooth address, and its own settings, and none of your chats. The microphone there is used only while the watch shows that it listens. What you type goes through the watch's own keyboard, and **Read aloud** uses the watch's own voice; those aren't part of Buddy. **Remove** on the phone shuts the watch out at once, and **Forget this phone** on the watch deletes the key there.
- **Phone tools on Tailscale** and **phone tools in your own sessions** let agents on your computers, or in a terminal app on this phone, use the tools above. Each needs a key that Buddy makes. What they read goes to those agents' AI services.
- **Remote Control** connects a session in Buddy with your Claude app (through Anthropic) or the ChatGPT app (through OpenAI).
- **SSH** into Buddy's Linux works from this phone only.

## What is stored on your phone

Your chats, settings, sign-ins, keys, rules and the agents' files are in the app's private storage. API keys that Buddy holds are encrypted. An incognito chat is deleted when Buddy restarts. You can delete each chat in the app, and uninstalling Buddy Code deletes everything. Android's own cloud backup is off for it.

With the **memory** skill on (off until you turn it on), the main note of what you asked to remember goes with your messages to the service of the chat's agent, and a topic note when the agent opens it. Not in incognito chats. The notes are files in Buddy Code's workspace; you can delete them there.

With **Hindsight** on (Settings → Memory, off until you turn it on), your messages, and with **Save as you chat** the answers, go to the Hindsight server whose address you entered, with its key if you gave one. What that server remembers about your message then goes with it to the service of the chat's agent. Never from incognito chats, notification rules or scheduled messages. Lines that look like passwords, keys, codes or card numbers are left out. What can't be sent yet waits on your phone. What the server keeps, and which services it uses itself, is up to that server; deleting a chat in Buddy Code doesn't delete it there.

A backup is a file you make yourself, in Downloads/Buddy. It holds your chats, settings and the agents' projects, but not your sign-ins or the API keys Buddy holds. Passwords and keys saved in your projects' files are in it. Files you save to Downloads stay there until you delete them.

## Downloads

Buddy Code downloads programs and models when you set them up: a small Linux from Alpine Linux (alpinelinux.org, or the server you choose), the agents from their makers or npm and PyPI (for Antigravity also a system library from Debian, deb.debian.org or snapshot.debian.org), Chromium for the background browser, and a model for this phone from Hugging Face (https://huggingface.co/privacy; if you chose a download server in mainland China, from ModelScope, modelscope.cn and modelscope.ai, where it has the same files). Those servers see your IP address and what is downloaded, and nothing else about you.

About once a day, on a network that isn't metered, Buddy Code also asks npm (registry.npmjs.org) and GitHub (github.com) for the newest version of some of the agents you installed, to tell you about updates. They see your IP address and which agent is asked about. Some agents look for their own updates with their makers too.

With **a model on this phone**, chats don't leave the phone, unless Hindsight is on: then your messages, and with **Save as you chat** the answers, go to your server.

## Permissions

Every permission of Buddy Code, what it is for, and what happens without it:

| Permission | What it is for |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Reaching the services above; waiting while the phone is offline |
| `HIDE_OVERLAY_WINDOWS` | Keeping other apps' windows off Buddy Code's screens and the small card on which you approve a step |
| `ACCESS_WIFI_STATE` | Offering the Wi-Fi network you are on when you set a scheduled message to start there |
| `POST_NOTIFICATIONS` | Approvals, finished tasks and work in progress. Without it, you see them only in the app |
| `VIBRATE` | A short buzz with an approval card or a reply |
| `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` | Voice input and live voice. Without them, you type |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Finishing the work you started (a task, an install, a download) while you use other apps, with a notification that says so |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Staying in reach of a watch you added, with a notification that says so |
| `FOREGROUND_SERVICE_MICROPHONE` | Keeping a live voice call going while you use another app |
| `WAKE_LOCK` | Finishing a rule's or a scheduled message's work, or a task you started on a watch, with the screen off, and answering a watch you added |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Asking Android not to hold back rules and scheduled messages, nor a watch. Without it, they may run late, and the watch may not reach Buddy |
| `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED` | Scheduled messages at their time, also after a restart. Without exact alarms, they come a few minutes late |
| `SET_ALARM` | Setting an alarm or a timer in your clock app when you ask for one |
| `READ_CALENDAR` | Reading your calendar, as above. Without it, agents can't |
| `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` | Your location, as above, never in the background. Without them, agents can't get it |
| `BLUETOOTH_CONNECT`, `BLUETOOTH` (Android 11 and older) | Starting a scheduled message when a Bluetooth device you pick connects; reaching a watch you added |
| Notification access | Notification rules, the notifications tool and what is playing, as above |
| Seeing installed apps | Naming apps in rules and for agents. Buddy Code sees only apps that have an icon to open them, and an app that lends the screen |

The app on the watch has five of its own: `BLUETOOTH_CONNECT` and `BLUETOOTH` (Android 11 and older) to reach your phone, `RECORD_AUDIO` to talk (without it, you type), `MODIFY_AUDIO_SETTINGS` to switch on the microphone on watches that keep it off, and `VIBRATE` for a question or an answer.

## Children

Buddy Code is for adults. It isn't directed at children, and we don't knowingly get data from them.

## Changes and contact

Changes to this policy are published here, with their history in the public repository. Questions, and requests to delete a report: [buddy.android.app@gmail.com](mailto:buddy.android.app@gmail.com).
