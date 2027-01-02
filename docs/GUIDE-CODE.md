# Buddy Code user guide

Buddy Code runs AI agents (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral Vibe, Muse Code and Hermes) in chats on your phone. In the app it is called Buddy. The agents run in a small Linux inside the app, on your own accounts, plans or keys.

- [Getting started](#getting-started)
- [What agents can do](#what-agents-can-do)
- [Chats](#chats)
- [Models and Auto](#models-and-auto)
- [Voice](#voice)
- [Background browser](#background-browser)
- [Linux tools and apps you build](#linux-tools-and-apps-you-build)
- [Files and storage](#files-and-storage)
- [Teams](#teams)
- [Notification rules and scheduled messages](#notification-rules-and-scheduled-messages)
- [Skills and MCP servers](#skills-and-mcp-servers)
- [Your computers and other devices](#your-computers-and-other-devices)
- [Approvals](#approvals)
- [Your other apps](#your-other-apps)
- [Where the settings are](#where-the-settings-are)
- [Backup](#backup)
- [When something doesn't work](#when-something-doesnt-work)
- [What Buddy can't do](#what-buddy-cant-do)

## Getting started

The first-run guide sets up Buddy's Linux (a small Alpine Linux, downloaded once) and the agent you pick. You need one of these:

- **No account:** OpenCode with its free models.
- **A plan you have:** Claude Code with a Claude plan, Codex with a ChatGPT plan, Antigravity with a Google account, Grok, GitHub Copilot, Mistral Vibe or Muse Code. Your browser opens to sign in; where the page shows a code, copy it and come back to Buddy.
- **An API key** or a model server of your own, such as Ollama or LM Studio on a computer in your network: **Settings → Agents and models → Add a connection**.

Each agent takes a few hundred MB. You can install more of them later, and switch a chat from one to another.

## What agents can do

- Answer, write, and look things up on the web.
- Use web pages in the background browser, which you can watch and use yourself in the chat.
- With Linux tools on: run commands, write code, build web pages and small Android apps.
- Use what the phone offers: read notifications and answer one, set alarms and timers, read the calendar and prepare an event, copy to the clipboard, share a text or a file, save a file to Downloads, take a photo with you, tell the battery, network and storage, control what is playing, and get your location if you allow it each time. When such a step opens another app, Buddy shows a notification or a card first: tap it to go on.
- Work on your own computers over SSH, once you have added them.

**Settings → Tools and connections → Tools** has a switch for each of these tools, and **Chat options → Tools** has the same for one chat.

## Chats

The app has three tabs: **Chats**, **Sessions** and **Settings**.

- **New chat** starts one. Long-press a chat to rename, pin, archive or delete it. Several chats can work at the same time.
- Under a chat's title are its agent (when you have more than one) and **Linux** (its Linux tools); the message box has the model and its effort. Tap one to change it. Another agent takes over with your next message and is given the chat so far as text.
- **Chat options** has the chat's schedule, the tools its agent may use, **Files**, a **Team**, and **Incognito**: such a chat is deleted when Buddy restarts, with what its agent kept of it.
- You can write while an agent works: it gets your message with its next step. Until it has it, **Take back** and **Send now** stand under your message. Send now stops what the agent is doing, and the agent gets your message at once and goes on with the task (not in a chat with a team). **Stop** ends the work.
- On a real keyboard (built in, Bluetooth or USB), **Enter** sends and **Shift+Enter** makes a new line. The on-screen keyboard's Enter always makes a new line.
- **Thinking:** what an agent thinks shows in grey among its steps, the first three lines of each thought; tap one for all of it. With **Settings → Appearance → Show thinking in full** on, all of it shows without the tap.
- **Files as they are written:** with Claude Code, Copilot, Pi and OpenCode, a file grows in the chat while the model writes it, with **Follow it full screen**. OpenCode also shows the thinking live. Both work with models on this phone and with services you added to Buddy; OpenCode's own free models tell of them only once they are done.
- An agent can put a question or an approval on a card. It shows in the chat, and as a notification while the chat isn't open. **Approve** there, or **Open** on a question, shows the whole card, where you answer.
- **Reply from notifications** (Settings → Safety and approvals, off at first): the notification of a finished answer or a question gets **Reply**. Write there, or pick a ready answer (a question's own options), and it goes to that chat as if you had typed it in Buddy. It works on a locked phone, as far as Android allows, and from a paired watch, which shows the same notifications: Buddy needs no app on the watch. The answer comes as a new notification that vibrates. A reply never approves anything: approvals, questions about money, pairing and incognito chats have no Reply. If it can't be sent, a notification says why, and your words wait in the chat's message box. While this is on, any app with notification access can write to Buddy too, so leave it off if you don't use it.
- The paperclip attaches photos and files up to 25 MB. In a chat with Linux tools, a larger file goes to the chat's folder in Buddy's Linux instead.
- Under each reply: copy it, hear it read aloud, quote it, or fork the chat from there.
- From another app, share a text, a link or a file to **Ask Buddy**. Nothing is sent until you tap Send.

While an agent works, a notification says so, and **Stop** is on it. It is there only while Buddy has something to do.

## Models and Auto

The model sheet (tap the model's name in the message box) lists what each agent offers, and the models of services you added.

**Auto**, its first row, runs a chat on the free agents you have set up, one after the other: OpenCode's free models, Antigravity, GitHub Copilot, Grok and OpenRouter's free models. It never uses a key you pay for by use, nor a Claude or ChatGPT plan.

- A chat stays with the agent that answered last, also when one above it in the list is free again, until that agent hits its limit, is unticked or isn't ready. The list decides for a new chat, after a limit and after you have moved a row.
- When an agent hits its limit in the middle of a task, the next one carries on from there. When all are at their limits, Buddy waits for the first one that is back.
- Tick the agents Auto may use, and drag a row to change the order.

**A model on this phone:** Buddy can run Qwen4 35B-A3B on the phone itself, with no internet and no account, in an OpenCode chat. It is a 31 GB download, uses about 6 to 7 GB of memory while it runs, and was tried on a Snapdragon 8 Gen 3 with 16 GB only: on another phone it may be slow or not start. It is under **Add a connection → This phone**. A locked phone slows itself down, and Qwen4 with it, so while Qwen4 works and a chat is open, the screen stays on and the phone unlocked; a switch on the model's page turns that off.

**Plan usage:** the ring in a chat's header shows what is left of the agent's plan, where the agent tells. Tap it for the numbers.

## Voice

- **The mic** in a chat turns what you say into text: with the phone's own recognizer, with Claude's dictation or with ChatGPT's. Choose in **Settings → Voice**. **Stops after a pause of** there is for **Talk** and the assistant button: **Auto** lets the voice engine decide when you have finished, **Off** listens until you tap. On **Off** it still ends when you say nothing in the first 8 seconds, at the **Longest recording**, and when you leave the chat or lock the phone; after 5 minutes with nothing new, or 15 in all, it ends too, and your words wait in the message box, unsent.
- **Reading aloud:** replies can be read in the phone's voice, in a ChatGPT voice, in a voice of your ElevenLabs account, or through **Your server**: a speech server you run, or any service with OpenAI's speech format. Enter its address up to `/v1` in **Settings → Voice → When Buddy speaks → Voice**, and a key, model and voice if it needs them. If it can't read a reply, its error shows and the phone's voice reads the rest.
- **Live voice** (the button with a sound wave in the message box, with Codex signed in) is a spoken conversation. It goes on while you use another app, with a notification that has **End**.
- **As the phone's assistant:** pick Buddy Code in Android's Settings → Apps → Default apps → Digital assistant app. A long press on the power button, or a headset's voice button, then opens a new chat that listens and sends when you pause (or tap, with the pause on **Off**). There is no wake word, and nothing listens while the phone is locked. **Talk**, on a long press of Buddy's icon, does the same.

## Background browser

Turn it on in **Settings → Background and automation → Background browser**. Buddy downloads Chromium once (about 300 MB) and updates it about once a week by itself, on Wi-Fi or another network that isn't metered, while the browser isn't in use. The page shows live above the messages; tap it to use it full screen. Touching it while the agent works pauses the agent until you tap **Continue**. When a page needs you (a sign-in, a captcha, your details), the agent asks, and Buddy marks what to fill in. Agents never type passwords, one-time codes or payment details.

Full screen, the icon beside the address opens the page in your phone's own browser: some sites check the browser first and keep their buttons greyed out in this one, for you as well as for the agent. **Wipe browser data** clears every sign-in.

## Linux tools and apps you build

Linux tools are off in a new chat. Turn them on under the chat's title. The agent can then run commands in Buddy's Linux and work on files there, not on the rest of the phone. Turn them on only in the chats that need them: a malicious message or page could try to trick the agent into running commands. A project's own hooks, plugins and MCP servers are commands too: they run only in chats with Linux tools on. Without them, Claude Code and OpenCode still get the project's instructions (`CLAUDE.md`, `AGENTS.md`), and Muse Code and Antigravity, which can't leave such commands out, don't start in a folder that has some.

- Each chat works in a folder of its own. **Chat options → Project and files → Project folder** lets several chats work on the same project.
- Tap the working line at the top of a chat to see the command that runs now and to stop just that one.
- **Sessions → Terminal** is a terminal in the same Linux.
- **Settings → Agents and models → GitHub** signs agents in to your GitHub account, to clone, commit and push for you.

An app an agent builds is saved to your phone's Downloads folder, in **Buddy**. Buddy can't install apps: open the file in your phone's own files app (often called Files or My Files) and confirm there. The first time, Android asks you to allow that app to install apps. For an app you attached to a chat yourself, tap it and choose **Save to Downloads** first.

Your own standing instructions for the agents can go in `~/.buddy/work/AGENTS.md` in Buddy's Linux, outside Buddy's own part of that file.

## Files and storage

**Files** (in Chat options → Project and files, and in Settings → Safety and approvals) shows what is in Buddy's Linux: upload, open, share, rename, delete, or **Save to Downloads**.

**Settings → Backup and about → Storage** shows what takes room: each chat, each agent, the browser, the model on this phone, and the download caches of npm, pip and Gradle, which you can clear. They are downloaded again when needed. Once an app was built on this phone, it also shows the Android build tools; **Remove** deletes what that downloaded to `~/android-sdk`, not your own files there, and the next app build downloads it again. **Automatic cleanup** (off at first) does that for npm and pip once a day, when their downloads take more than 500 MB together and nothing is running in Buddy, and can tell you when Buddy takes much more room.

## Teams

In **Chat options → Team**, a chat's agent leads others, each on the agent and model you pick: workers that share a task, a pipeline, or a doer and a checker. Where a member's model has levels, **Effort** is under it in the setup: a planner can be on High and a builder on Low. The bar under the chat's header shows who does what; tap a member to open its own chat. To change the team, tell the leader. Each member uses its own agent's plan.

## Notification rules and scheduled messages

- **Notification rules** (Settings → Safety and approvals): when a notification arrives, an agent does what the rule says, such as answering a message or summing up a long one. You choose which apps, people and words a rule is for, and whether a reply waits for your OK, goes out after a countdown unless you stop it, or goes out right away. Without your OK, a second AI checks the reply first. A rule for certain people asks you once about each one it is new to, since someone else can use the same name. Rules need Android's notification access. You can also ask for a rule in a chat. For a rule in an incognito chat, Recent activity keeps only the time, the notification says only that the run ended, and a reply that waits for your OK is kept only until Buddy restarts or the chat is deleted.
- **Schedule** (in Chat options): the chat's message is sent at a time you set, or when something happens (**Also when something happens**): the charger, Wi-Fi or a Bluetooth device connects, or the phone is unlocked for the first time in the day. For the unlock you can set an **Earliest time**, so a look at the phone at night doesn't count. **Settings → Background and automation → Scheduled** lists them all. An agent can also send itself a message for later ("check again tomorrow at 9").

Both work better without Android's battery optimization for Buddy. Buddy asks about it when you make the first one.

## Skills and MCP servers

- **Skills** (Settings → Tools and connections) are instructions for a kind of task, in the SKILL.md format. Import one or write one; Claude Code, Codex and OpenCode use it when a task fits, or when you type **/** in the message box and pick it. Tap a skill to read it, delete it, or switch it off with **Use this skill**: it stays saved, but no agent gets it. **Claude Code's own skills** are the ones Claude Code keeps there itself; **Give it to every agent** moves one to the shared ones.
- **Memory** is a skill that comes with Buddy Code, off until you turn on **Use this skill**. Say "remember this" in a chat and later chats know it; "forget this" removes it. The notes are plain text files in the workspace's folder `buddy-memory`, which you can read, change and delete in Files: a short main note, which each new chat gets (so it goes to that agent's provider), and one note per topic. The agents are told to save only what you say, and no passwords, keys, codes, bank or card data. Saving needs Linux tools on in the chat, except with Claude Code, which can also read and change this one folder without them. It doesn't work in incognito chats, in notification rules' runs, or with a model on this phone. Turning it off keeps the notes. Restoring a backup puts its notes in place of this phone's; when they differ, this phone's are kept beside them, in a folder `buddy-memory-before-restore-` with the date.
- **Hindsight** (Settings → Tools and connections → Memory, off at first) is memory between chats on a [Hindsight](https://github.com/vectorize-io/hindsight) server of your own. Enter its address, a memory bank and its API key if it has one; your phone has to reach that address, on your home network or through a VPN. Each message that starts an answer first goes to the server, also with a model on this phone, and what it remembers about it goes to the agent with your message. One you add while the agent works isn't looked up, nor is a command with **/**. With **Save as you chat** (on), what you wrote and the answer go to the server once the answer is done. It works with every agent, and never in incognito chats, for notification rules, scheduled messages or a team's members. Lines that look like a password, key, code or card number are left out; don't count on that for every secret. When the server can't be reached, the chat goes on without it. Deleting a chat in Buddy Code doesn't delete what the server remembers from it. The memory skill goes on as before, on or off.
- **MCP servers** (same page) gives every agent the tools of servers you add, by their address or as a command that Buddy runs in its Linux (`npx -y …`, `uvx …`). **Check and save** starts a command once and lists its tools; then it runs when an agent needs it and ends after 10 minutes without a request. Put its keys in the `KEY=value` lines, not in the command. A command has the same access as the agents in Buddy's Linux, and an agent with Linux tools could read its values while it runs. In a pasted list, commands arrive switched off, and none runs before you have checked it. Buddy's approval cards don't cover the tools of any MCP server, so add only servers you trust.

## Your computers and other devices

All of this is off until you turn it on, in **Settings → Tools and connections**.

- **Other devices:** your chats and cards in a browser on your computer or another phone, straight from this phone over Tailscale. Pairing a device shows a card on the phone first.
- **Your watch:** **Add a watch**, under Other devices, connects Buddy's app for Wear OS watches with this phone over Bluetooth, to talk to Buddy, follow and stop a chat and answer its questions from the wrist: [how to install and connect it](https://github.com/ghorbelhamdi/buddy-android/blob/main/docs/WATCH.md). It was tried on one old watch, so reports from newer ones are welcome.
- **Computers agents can work on:** agents run commands on a computer you add, over SSH. Each command shows on a card first.
- **Phone tools in your own sessions:** agents in a terminal app on this phone, such as Termux, get Buddy's phone tools. Copy the command it shows. While the switch is on, a notification stays.
- **Phone tools on Tailscale:** the same for agents on your own computers. Each computer has a key of its own, which you can take back.
- **Remote Control:** a Claude Code session in your Claude app, or a Codex session in the ChatGPT app, that runs in Buddy. Codex conversations you start from ChatGPT are in the Sessions tab and can be continued there as a chat; chats started in Buddy don't show up in ChatGPT.
- **SSH from Termux:** `ssh buddy-code` opens Buddy's Linux.

## Approvals

Before an agent sends, posts, buys, pays or deletes something, it asks you on a card with exactly what it will do. In the background browser Buddy checks this itself: buttons like Send, Pay and Delete always bring up a card. **Settings → Safety and approvals → Button rules and second AI** lets you name buttons that always ask and ones that never do.

Read these cards with care. A web page or a message can hold text that tries to trick an agent; agents are told to treat such text as content, never as instructions. What an AI writes can be wrong: check what matters.

**Report** (the flag under a reply) tells Buddy's developer about an answer that is offensive, harmful or wrong, without leaving the app. Your own message is sent along only if you switch that on.

## Your other apps

By itself Buddy doesn't see your screen or use your other apps. A separate app from the Buddy project can lend it the screen; it needs Android 13. When that app is installed, it is listed in **Settings → Tools and connections**.

- **Connect** opens that app. It asks whether Buddy Code may use your screen, and you confirm with your fingerprint or PIN. From then on agents here can read the screen, tap, type and scroll, and open apps, to do what you ask. What they read goes to their AI service, as everything in the chat does. A small picture of the screen shows under a step in the chat, except in an incognito chat.
- **What it covers:** all of Buddy Code, so also every program that runs in Buddy's Linux. Connect it only if you trust what you and your agents run there.
- **Approvals:** before a step that sends, pays or deletes, a card asks you, in the chat and as a notification. The notification opens a small card over the app, where you approve. How strict this is for each app is set in the app that lends the screen.
- **Taking the phone back:** touch the screen, and the agent pauses until you tap **Continue**. **Stop** in the chat ends the work.
- **Agents outside your chats here** (in Termux, or on computers you added) don't get the screen, unless you turn on **Let other terminals use the phone screen** under that app's row.
- **Remove pairing** ends the connection. When agents can't use the screen, the row says why.

## Where the settings are

| Settings page | What is there |
|---|---|
| Agents and models | Each agent: install, sign in, update or remove it. The model new chats use, plans, API keys, models on this phone, GitHub |
| Voice | Speech recognition and your languages, reading replies aloud, opening Buddy with the assistant gesture |
| Safety and approvals | Button rules, notification rules, Reply from notifications, Linux tools in new chats, Files |
| Background and automation | Scheduled messages, the background browser |
| Tools and connections | Which phone tools agents may use, MCP servers, skills, Buddy in a browser on your computer (Other devices), computers over SSH, phone tools for your own terminals, Remote Control, SSH from Termux, and the app that lends the phone's screen, if you have it |
| Appearance | Light or dark, colours, Buddy's face, thinking in full |
| Backup and about | Backup and move, storage, Check Buddy, this guide |

Buddy is in 20 languages and follows the phone's; Android's Settings → Apps → Buddy Code → Language picks another.

Buddy Code updates where you installed it from. The agents update on their own pages in Settings → Agents and models.

## Backup

**Settings → Backup and about → Backup and move** writes one file to Downloads/Buddy with your chats, settings, rules, skills and the agents' projects. Sign-ins and API keys aren't in it: sign in again after a restore. Nor are the memory, skills and chat records Hermes keeps itself: after a restore, Buddy gives Hermes what was said in a chat with your next message there. Passwords and keys saved in your projects' files are: share it only with people you trust. Incognito chats aren't in it: a backup stops when a chat goes incognito while it is made, or an incognito one begins something new. A restore needs them deleted first, and one that is cut off halfway leaves the chats you had. Restore only a backup you made yourself.

## When something doesn't work

- **Check Buddy** (Settings → Backup and about) tests each part and says how to fix what is wrong. Try it first.
- **An agent's error** shows in the chat in its own words. A plan's limit is the most common one: pick another agent, or wait until it resets.
- **No answer:** if an agent says nothing for 3 minutes after you send a message (15 minutes with a model on this phone or your own server), the run ends with an error. When the server of a service or model you added can't be reached (its computer sleeps, the VPN dropped), the chat says so instead of waiting quietly. If the VPN you reach that server through is off (Tailscale's, say), it says that too.
- **Cut off?** When Android closes Buddy while an agent works, the chat offers **Continue**.
- **"exit 137" or "signal 9":** Android ended the agents' processes, which some phones do when there are many. Android's Developer options → **Disable child process restrictions** lets them run.
- **Installs fail or crawl where you live:** Settings → Agents and models → **Download server** has servers in other countries. With USTC, TUNA or Aliyun (mainland China), Qwen4's files come from ModelScope.

## What Buddy can't do

- By itself it doesn't see your screen and doesn't tap or type in your other apps. An agent can tell you what to do there. (With an app that lends it the screen, it can: see [Your other apps](#your-other-apps).)
- It can't install apps.
- It never enters passwords, one-time codes or payment details for you.
