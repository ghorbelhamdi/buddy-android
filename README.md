<p align="center">
  <img src="docs/banner.png" alt="Buddy: Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot and Pi in a bubble on your Android phone" width="100%">
</p>

<p align="center">
  <a href="https://github.com/ghorbelhamdi/buddy-android/releases/latest"><img src="https://img.shields.io/github/v/release/ghorbelhamdi/buddy-android?style=for-the-badge&label=release" alt="Latest release"></a>
  <a href="https://github.com/ghorbelhamdi/buddy-android/releases"><img src="https://img.shields.io/github/downloads/ghorbelhamdi/buddy-android/total?style=for-the-badge" alt="Downloads"></a>
  <a href="https://f-droid.org/packages/app.buddy.assistant/"><img src="https://img.shields.io/f-droid/v/app.buddy.assistant?style=for-the-badge&logo=fdroid&logoColor=white" alt="Buddy on F-Droid"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11+">
  <a href="https://www.producthunt.com/products/buddy-20"><img src="https://img.shields.io/badge/Product_Hunt-Buddy-DA552F?style=for-the-badge&logo=producthunt&logoColor=white" alt="Buddy on Product Hunt"></a>
  <a href="https://glama.ai/mcp/servers/ghorbelhamdi/buddy-android"><img src="https://glama.ai/mcp/servers/ghorbelhamdi/buddy-android/badges/score.svg" alt="Buddy MCP server on Glama" height="28"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache_2.0-blue?style=for-the-badge" alt="License: Apache-2.0"></a>
</p>

<p align="center">
  <a href="https://trendshift.io/repositories/289557"><img src="https://trendshift.io/api/badge/repositories/289557" alt="Buddy on Trendshift: #1 on GitHub Trending for Java" width="250" height="55"></a><br>
  <sub>#1 on GitHub Trending for Java</sub>
</p>

<p align="center">English | <a href="README.zh-CN.md">简体中文</a></p>

# Buddy

**A floating chat bubble that lets Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot or Pi use your Android phone.**

Type or say what you want, like "reply to Sam that I'm running late" or "add a Switch 2 to my Amazon cart". Buddy reads the screen, taps and types to get it done, and asks you before anything is sent, posted, bought or deleted.

It runs inside the app, on your own plan: [Claude Code](https://docs.claude.com/en/docs/claude-code) with your Claude plan, Codex with your ChatGPT plan, Google's [Antigravity CLI](https://antigravity.google) with your Google account, xAI's [Grok Build](https://x.ai/build) with your Google or X account, [GitHub Copilot CLI](https://github.com/github/copilot-cli) with your GitHub Copilot plan (Copilot Free works too), [Pi](https://pi.dev) with the plan or API key you connect to it, Mistral Vibe with your Mistral account, Muse Code with your Meta account, [Hermes](https://github.com/NousResearch/hermes-agent) with your ChatGPT or Claude plan or an API key, or [OpenCode](https://opencode.ai) with its free models and no account at all. No PC, no adb, no root, and no API key needed (you can add keys for other services, such as DeepSeek or OpenRouter, and use them with Claude Code, Codex or OpenCode).

<p align="center"><a href="https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy.apk"><b>Download the APK</b></a> · <a href="https://f-droid.org/packages/app.buddy.assistant/">F-Droid</a> · <a href="https://ghorbelhamdi.github.io/buddy-android/">Website</a> · Android 11+, 64-bit</p>

<div align="center">

https://github.com/user-attachments/assets/d07936fc-4788-4ab5-a105-31b3e9aeba4f

<sub>Codex turns on the lights while OpenCode's free model adds a Switch 2 to the Amazon cart (real recordings, waiting sped up)</sub>
</div>

<table>
  <tr>
    <td width="33%" align="center"><img src="docs/screens/chats.jpg" alt="Chats with different agents"><br><sub>Chats with any agent</sub></td>
    <td width="33%" align="center"><img src="docs/screens/chat.jpg" alt="A chat with grouped tool calls"><br><sub>Tool calls fold into one line</sub></td>
    <td width="33%" align="center"><img src="docs/screens/settings.jpg" alt="Settings"><br><sub>Setup guide and themes</sub></td>
  </tr>
</table>

## What it can do

| | |
|---|---|
| **Uses your apps** | Messages, shopping, smart home, settings: anything on screen. Add instructions while it works. |
| **Asks first** | Approve, Deny or Change before anything is sent, posted, bought or deleted. |
| **Shows you how** | "Show me how to turn on dark mode": it points at each step and waits for your tap. |
| **Acts on notifications** | "When a customer asks on WhatsApp, reply with our opening hours", with your OK, a countdown you can stop, or right away. |
| **Voice** | Talk to it and have replies read aloud. |
| **Background mode** | The agent works in your apps on a screen of its own that you don't see, while you keep using your phone. Set up once with the phone's own Wireless debugging, no computer; watch it live in the chat. Optional: let it run `adb shell` commands on the phone, each one approved by you. |
| **Teams** | Several agents in one chat, each on its own agent and model ("Claude Code leads, Codex builds, Pi checks"): pick a shape (leader + workers, pipeline, doer + checker), and the chat's agent leads. Or just ask: "compare this on eBay, Amazon and AliExpress" and it adds members that each work in an app on a hidden screen of their own, at the same time. Each answers in the chat in its own colour; you see every member's screen in the team panel. |
| **Background browser** | Web pages in a browser inside Buddy, without taking over your screen, even while the phone is locked. Watch and use it live in the chat; it marks what you need to do (sign in, a captcha) and never types your passwords. |
| **Routines** | "Save that as a routine": the steps of a task the agent did, run again in seconds from Settings, with blanks for what changes (a name, a time). Same checks and cards as the agent. |
| **Memory** | "Remember this", and later chats know it. Off until you turn it on; plain text notes you can read, change and delete. |
| **Hindsight** | Memory between all your chats, on a [Hindsight](https://github.com/vectorize-io/hindsight) server of your own. Optional, and off until you turn it on: [more](#memory-between-chats). |
| **Dream** | At night, while the phone charges, a model on the phone goes through your chats and remembers what matters about you. Optional, and off until you turn it on: [more](#memory-between-chats). |
| **On your computer** | Your chats, cards, files and the phone's screens in a browser on your computer, straight from the phone over Tailscale: no account, no server. Agents can also run commands on your computer over SSH, each one approved first. |
| **On your watch** | Talk to Buddy from a Wear OS watch, follow a chat, stop it and answer its questions, over Bluetooth to your own phone. Get [buddy-watch.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk); with Buddy Code, the watch app is also on Google Play, in a closed test: [how to set it up](docs/WATCH.md). |
| **Files** | Browse Buddy's Linux, upload files of any size from the phone or your computer, and take out what agents made. Give a chat a project folder to work in. |
| **Builds apps** | Turn on Linux tools in a chat and "make me a calculator app" builds a real APK on the phone; the GitHub version also installs it for you. |
| **Phone tools anywhere** | The same tools as a local MCP server for your own Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot or Pi sessions, or over stdio with [mcp-bridge](mcp-bridge) for clients that start servers as commands. |

<p align="center">
  <a href="docs/images/teams-setup.jpg"><img src="docs/images/teams-setup.jpg" alt="Setting up a team on one sheet: its shape, and each member's agent and model" width="250"></a>
  <a href="docs/images/teams-panel.jpg"><img src="docs/images/teams-panel.jpg" alt="The team panel: a leader and four workers, each on its own agent" width="250"></a>
  <a href="docs/images/teams-chat.jpg"><img src="docs/images/teams-chat.jpg" alt="A team chat: the team bar, four answers folded into one round, and the leader's reply" width="250"></a><br>
  <sub>A team: set it up on one sheet, see it in its shape, and work with it in the chat</sub>
</p>

<p align="center">
  <a href="docs/images/other-devices-card.png"><img src="docs/images/other-devices-card.png" alt="Buddy's chats in a browser on a computer, with an approval card" width="640"></a><br>
  <sub>The same chats on your computer (Settings → Other devices)</sub>
</p>

> **Status:** Buddy works well day to day but has rough edges. Tested most on a OnePlus 12. Buddy is an independent project, not made by or affiliated with Anthropic, OpenAI, Google, xAI, GitHub or the other companies whose agents it runs.

## How it works

```
Buddy app / bubble ──► Buddy's Linux (Alpine via proot): claude, codex, opencode, agy, grok, copilot or pi
        ▲                                                     │
        └──────────── streamed replies ◄──────────────────────┤
                                                              ▼
Buddy accessibility service ◄──── MCP on 127.0.0.1 (phone tools)
```

Buddy is a normal Android app with an accessibility service, the kind of permission screen readers use. The agent runs in a small Linux inside the app and uses Buddy's phone tools (read the screen, tap, type, scroll, open apps) over a local MCP server. No adb or Wireless debugging, and it works without Wi-Fi.

<a id="setup"></a>

## Install

**Which one?** Most people want **Buddy**. Take **Buddy Code** if you prefer Google Play and don't need it to use your other apps. [How they compare](#buddy-buddy-code-and-buddy-mcp).

**Buddy** (64-bit phone, Android 11 or newer)

1. Download [buddy.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy.apk) and open it, or get it from [F-Droid](https://f-droid.org/packages/app.buddy.assistant/).
2. If Android asks, allow your browser to install apps. If Play Protect stops it, tap **More details → Install anyway** ([no such button?](docs/GUIDE.md#setup-in-detail)).
3. Open Buddy and follow the setup: pick an agent, sign in, and try a first task.
4. Is the accessibility switch greyed out, or does Android say access was denied? [Here's how to allow it](docs/GUIDE.md#accessibility-is-greyed-out), with pictures. Or tap **Continue with chat only** to go on without it.

**Buddy Code** (Google Play, in testing, Android 11 or newer)

1. [Join the group](https://groups.google.com/g/buddy-code-testers).
2. With the same Google account, [become a tester](https://play.google.com/apps/testing/app.buddy.code), then install it from the Play Store.
3. Want it to use your other apps? Also install [buddy-mcp.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-mcp.apk) (Android 13 or newer) and [connect the two](docs/MCP-PAIRING.md).

**Buddy Watch** (optional, for a Wear OS watch)

- **With Buddy:** install [buddy-watch.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk) on the watch from a computer.
- **With Buddy Code:** [join the test](docs/WATCH.md#with-buddy-code-google-play), then install Buddy Code on the watch from Google Play.

Then connect it on the phone under **Other devices → Add a watch**: [step by step](docs/WATCH.md).

**Accounts:** a Claude, ChatGPT or Google account for those agents (Grok: a Google or X account; Copilot: a GitHub account; Pi: any plan or API key it supports). OpenCode's free models need no account.

**Good to know:** the GitHub and F-Droid versions are the same app with the same signature, so you can switch between them without reinstalling. New versions reach F-Droid some days later. Official builds come only from [our GitHub releases](https://github.com/ghorbelhamdi/buddy-android/releases), F-Droid and, for Buddy Code, Google Play. (Google Play turned Buddy itself down: its policy doesn't allow apps that use accessibility to carry out tasks.)

### Buddy, Buddy Code and Buddy MCP

<img src="docs/images/buddy-apps.png" width="560" alt="Buddy and Buddy Code compared: both have agents in chats, Linux tools, a browser, voice and schedules. Buddy uses your other apps; Buddy Code does with Buddy MCP. Only Buddy has the bubble, background mode and app installs.">

| App | What it is | Uses your other apps | Where to get it | Android |
|---|---|---|---|---|
| **Buddy** | The full app, described on this page | Yes | GitHub, F-Droid | 11+ |
| **Buddy Code** | The same agents in chats, with Linux tools, a background browser, voice and schedules, and no accessibility service: [guide](docs/GUIDE-CODE.md) | Only together with Buddy MCP | Google Play, in testing: [join the group](https://groups.google.com/g/buddy-code-testers), then [become a tester](https://play.google.com/apps/testing/app.buddy.code) | 11+ |
| **Buddy MCP** | A small app that lends Buddy Code the phone's screen: [guide](docs/MCP-PAIRING.md) | Yes, for Buddy Code | [buddy-mcp.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-mcp.apk) | 13+ |
| **Buddy Watch** | Talk to Buddy from your watch and answer its questions: [guide](docs/WATCH.md) | No | [buddy-watch.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk); for Buddy Code also Google Play, in testing | Wear OS, 6+ |

If you use Buddy, you don't need Buddy Code or Buddy MCP.

## Local models

**On the phone itself:** Settings → Agents and models → Add a connection → **This phone**. Download Gemma 4 or Qwen3.5 (1.2–5.2 GB) and Buddy runs it with llama.cpp on the phone's NPU (Snapdragon 8 Gen 2 and newer), GPU or CPU, offline. Chats with it use lite mode: a short prompt and a dozen phone tools, more when needed. On a OnePlus 12, Gemma 4 E2B on the NPU reads about 2,000 tokens/s and writes about 24/s: fine for simple requests like the battery or a timer, not reliable for long tasks.

**Qwen4 35B-A3B on the phone:** a much bigger model on Buddy's own engine, which runs it on the phone's GPU and reads most of it from storage as it needs it. It can work through longer tasks offline, such as building and installing an app. It's a 31 GB download, tested only on a Snapdragon 8 Gen 3 with 16 GB of memory, where it reads about 55 tokens/s (58 at best) and writes 9 (13 at best). **[How to set it up](docs/QWEN4.md)**. (F-Droid's version of Buddy comes without it.)

<p align="center">
  <a href="https://youtu.be/-6bVJiMW05o"><img src="docs/images/qwen4-offline.gif" alt="Qwen4 on the phone turns on airplane mode, then builds, installs and tests a dice app" width="320"></a><br>
  <sub>Qwen4 on the phone turns on airplane mode, then builds, installs and tests an app. Waiting sped up, as marked: <a href="https://youtu.be/-6bVJiMW05o">the uncut version</a></sub>
</p>

**On your computer:** Run the model on your own computer and nothing goes to an AI company. Start [Ollama](https://ollama.com), LM Studio or llama.cpp's server on a PC (for Ollama, set `OLLAMA_HOST=0.0.0.0` and a context of at least 48k tokens, e.g. `OLLAMA_CONTEXT_LENGTH=49152`; OpenCode keeps a big part of the context free for the answer, and with less it fails before the first one). In Buddy, pick **Local model** in the setup guide (Settings → the setup card → *Open the step-by-step guide* opens it again later): it sets up OpenCode, asks for your server and makes it the default for OpenCode's chats. Or add it by hand: Settings → Agents and models → Add a connection → **Servers**, then **Ollama**, **LM Studio** or **llama.cpp** for a sheet with its usual address filled in (**Add a server** opens the same sheet; its Service menu switches to another). Either way, put the PC's address on your Wi-Fi instead of `localhost` and leave the key empty. Plain `http://` works on your own network and over Tailscale.

What to expect, from tests on an RTX 2060 Super (8 GB): Qwen3 8B and Qwen3 4B handle simple one-step requests, like the battery level or the phone's status. Multi-step tasks on the screen are another matter: in a calculator test the 4B tapped the wrong buttons and then said it had worked. For real tasks, use a bigger model that's good at tool calling. The first answer of a chat takes longest, since the model first reads about 13k tokens of instructions and tool descriptions.

## Memory between chats

Three ways to have Buddy remember, each off until you turn it on. They work alone or together.

| | What it does | Where it's kept |
|---|---|---|
| **Memory skill** | Remembers what you ask it to: "remember this" | Plain text notes on the phone |
| **Hindsight** | Looks up what fits your message before the agent answers, and saves your chats as you go. Works with every agent, also in lite mode | A [Hindsight](https://github.com/vectorize-io/hindsight) server of your own |
| **Dream** | Between 22:00 and 7:00, while the phone charges and you don't use it, a model on the phone picks out which of your messages say something lasting about you, and keeps them in your own words | Your Hindsight server, or the memory skill's notes when there is none or it can't be reached |

**Set up Hindsight:** Settings → Tools and connections → **Memory**. Enter the server's address, a memory bank and its API key if it has one. The phone has to reach that address, on your home network or over a VPN such as Tailscale.

**Set up Dream:** on the same page. It needs a model from **This phone** and either Hindsight or the memory skill. **Dream now** runs it at once. Small models pick wrongly now and then: in a test with 50 messages on a computer, Gemma 4 E2B found 20 of the 23 worth keeping and also kept 7 of the others; Qwen3.5 2B found 15 and kept 4.

Hindsight and Dream never use incognito chats, and leave out lines that look like passwords, keys or card numbers (don't count on that for every secret). Deleting a chat in Buddy doesn't delete what your server remembers from it. More in the [guide](docs/GUIDE.md).

## Troubleshooting

- **Accessibility is greyed out, or Android says access was denied:** [allow it in a few taps](docs/GUIDE.md#accessibility-is-greyed-out), with pictures and a short recording.
- **Android blocks the install:** tap **More details → Install anyway**. [No such button?](docs/GUIDE.md#setup-in-detail)
- **Antigravity doesn't stay signed in:** update to Buddy 3.2.0 or newer, then sign in once more.
- **Something else:** Settings → **Check Buddy** shows what is wrong, and **Report a bug on GitHub** there fills in the report for you.

## Updating

Install the new APK over the old one: chats, settings and sign-ins stay (don't uninstall first). You can also ask Buddy to *"update yourself"*, or let [Obtainium](https://obtainium.imranr.dev) or F-Droid do it ([how](docs/GUIDE.md#updating)).

## Security

An accessibility service is powerful, so please read this.

- **Local only.** The phone tools listen on `127.0.0.1` with a random per-install token.
- **Buddy enforces the approvals, not the agent.** Messaging, shopping and money apps start on Ask first: Buddy itself stops on buttons like Send, Pay and Delete until you OK them.
- **Prompt injection is the main risk.** A message or web page could try to give the agent orders. On-screen text is treated as content, and the approval card is the backstop, so read it.
- **No passwords.** Buddy never types passwords, codes or payment details; it hands those to you.
- **What leaves the phone:** only what the agent sends to its provider (Anthropic, OpenAI, Google, xAI, OpenCode's service or the provider you connected) to answer you. With Hindsight on, your messages also go to the server you entered, and so do the answers while **Save as you chat** is on.

More in [Security in detail](docs/GUIDE.md#security-in-detail). Found a problem? Please open a private security advisory instead of a public issue.

## FAQ

**What does it cost?** Buddy is free. The agent uses your plan's limits, or nothing at all with OpenCode's free models (no account) or Antigravity's free plan (Google account).

**iPhone?** No. iOS doesn't let apps operate other apps.

**Which phones?** 64-bit Android 11 or newer. On some brands, set Buddy's battery use to *Unrestricted*.

**Does it need a computer, adb or root?** No.

## Learn more

- [User guide](docs/GUIDE.md): chats, models, voice, notification rules, the bubble, Remote Control, SSH and Linux tools
- [Benchmark](benchmark/README.md): which model uses a phone best
- [Privacy policy](docs/PRIVACY.md)
- Buddy Code: [guide](docs/GUIDE-CODE.md), [privacy policy](docs/PRIVACY-CODE.md)
- Buddy MCP: [guide](docs/MCP-PAIRING.md), [privacy policy](docs/PRIVACY-MCP.md)

**In the press:** [ProPakistani](https://propakistani.pk/2026/10/12/this-free-android-app-lets-claude-code-use-your-phone/), [The Neutral](https://theneutral.pk/this-free-android-app-lets-ai-control-your-phone-without-a-pc/), [Trendshift](https://trendshift.io/repositories/289557) (October 2026)

## Contributing

Bug reports, ideas, translation fixes and code are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). For code, start with an issue. If Buddy is useful to you, a ⭐ helps other people find it.

## For developers

```
git clone --recurse-submodules https://github.com/ghorbelhamdi/buddy-android.git
./gradlew assembleRelease     # Android Studio / Gradle
./build.sh                    # on the phone in Termux, no Gradle → build/buddy-release.apk
```

proot and libandroid-shmem are git submodules in `third_party/` (`git submodule update --init` in an existing clone). `build.sh` needs `pkg install openjdk-17 aapt2 d8 apksigner python clang make` and android.jar from platform-36 at `~/android-sdk/android-36/android.jar`. It creates a signing key at `~/.buddy-keys/release.jks` on first run: back it up, since updates must be signed with the same key. Gradle release signing reads `BUDDY_KEYSTORE` and `BUDDY_KEYSTORE_PASSWORD` (optionally `BUDDY_KEY_ALIAS`, `BUDDY_KEY_PASSWORD`). The version lives in `BuildInfo.java`, and the project layout is in [CONTRIBUTING.md](CONTRIBUTING.md#project-layout).

The same source also makes Buddy Code (`APP=play ./build.sh`), Buddy MCP (`APP=mcp ./build.sh`) and the watch app (`APP=watch ./build.sh`, and as a part of Buddy Code `APP=watch-play ./build.sh`).

## License

[Apache-2.0](LICENSE). Geist fonts: SIL Open Font License. Icons: Material Symbols (Apache-2.0). Bundled proot (GPL-2.0), talloc (LGPL-3.0) and libandroid-shmem (BSD-3-Clause): see [third_party](third_party/README.md) for licences and source.
