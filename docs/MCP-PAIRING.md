# Buddy MCP: let Buddy Code use your phone's screen

Buddy Code, the app on Google Play, runs AI agents in chats. By itself it can't see or use your other apps. **Buddy MCP** is a second, small app that lends it the screen: once you connect the two, agents in Buddy Code can read the screen, tap, type, scroll and open apps to do what you ask.

- [Do I need it?](#do-i-need-it)
- [Install it](#install-it)
- [Android blocked the install?](#android-blocked-the-install)
- [Turn on screen access](#turn-on-screen-access)
- [Allow restricted settings](#allow-restricted-settings)
- [Connect Buddy Code](#connect-buddy-code)
- [What the connection allows](#what-the-connection-allows)
- [While an agent uses the phone](#while-an-agent-uses-the-phone)
- [Settings](#settings)
- [Disconnect](#disconnect)
- [When something doesn't work](#when-something-doesnt-work)

## Do I need it?

| You have | Buddy MCP |
|---|---|
| **Buddy Code** (Google Play) | Install it if agents should use your other apps. Everything else in Buddy Code works without it |
| **Buddy** (GitHub or F-Droid) | You don't need it: Buddy uses the screen itself, and doesn't connect to Buddy MCP |

It needs Android 13 or newer, and Buddy Code on the same phone, in the same user profile. If Buddy is installed too, turn on the screen access of only one of them, or agents in both could use the screen at the same time. Buddy MCP tells you when both are on.

## Install it

Download `buddy-mcp.apk` from [Buddy's releases on GitHub](https://github.com/ghorbelhamdi/buddy-android/releases) and open it on the phone. It isn't on Google Play.

It has no internet access, so it can't look for updates itself. Install a newer one over it: your settings and the connection stay. [Obtainium](https://obtainium.imranr.dev) can do it for you: add `https://github.com/ghorbelhamdi/buddy-android` and set **Filter APKs by regular expression** to `^buddy-mcp\.apk$`. Keep both apps up to date: when their versions are too far apart, Buddy Code says which one to update.

## Android blocked the install?

Play Protect may say *"App blocked to protect your device"* for apps that use accessibility and come from a browser: tap **More details → Install anyway**, or install it from a file manager.

In some countries Play Protect's stricter mode (enhanced fraud protection) shows no *Install anyway*. Then install it from a computer with `adb install buddy-mcp.apk`. Or turn off **Play Store → Play Protect → ⚙ → Scan apps with Play Protect** just for the install, and turn it back on right after.

## Turn on screen access

Open Buddy MCP. Its first page says what it does; tap **Turn on**, and turn on **Buddy MCP** in Android's accessibility settings. Allow its notifications too: the one that shows while an agent uses the phone has **Stop** on it.

## Allow restricted settings

Android doesn't let an app installed from a file have accessibility access at first: the switch is grey, or a message says *"Restricted setting"* or that access was denied.

1. Try the switch once. The menu entry in step 3 only shows after Android has denied it.
2. In Buddy MCP, tap **Did Android deny it?**, then **App info**.
3. Tap **⋮** at the top right → **Allow restricted settings**.
4. Go back to the accessibility settings and turn on **Buddy MCP**.

## Connect Buddy Code

1. In Buddy Code, open **Settings → Tools and connections**. Buddy MCP is listed there once it is installed. Tap **Connect**.
2. Buddy MCP opens and shows which app asks: its name, where it was installed from and the start of its certificate.
3. Tap **Allow** and confirm with your fingerprint or PIN.

Buddy Code then says **Connected**. You can connect before you turn on screen access; agents can use the screen once it is on.

## What the connection allows

- **See the screen:** the text and buttons of the app in front, and pictures of it.
- **Tap, type and scroll** there, and **open apps and links**.

It counts for Buddy Code as a whole. That is each of its chats and rules, and **every program that runs in Buddy Code's Linux tools**: commands an agent runs, and packages it or you install there. Such programs run as part of Buddy Code, so neither Android nor Buddy MCP can tell them apart from it. Connect Buddy Code only if you trust what runs in its Linux.

No other app can connect. Android tells Buddy MCP which app sends each request, and Buddy MCP answers only a Buddy Code that is signed by Google Play or by the Buddy project, and that you allowed. Agents in Termux and on your computers, which reach the phone through Buddy Code, don't get the screen unless you turn on **Let other terminals use the phone screen** in Buddy Code.

What agents read goes to their AI provider: see the [privacy policy](PRIVACY-MCP.md).

## While an agent uses the phone

- **Touch the screen** and the agent pauses, as it does when a call comes in. **Continue** lets it go on.
- **Stop** is on Buddy MCP's notification, and on the bar that shows while it is paused. **Stop now** on Buddy MCP's page does the same.
- **Before a step that sends, pays or deletes**, Buddy Code asks you on a card, in the chat and as a notification. The notification opens a small card over the app, where you approve. If the screen has changed by then, nothing is tapped.
- **Passwords, one-time codes and payment details** are left to you.
- **Approved actions** on Buddy MCP's page lists the last 50 steps that needed an OK, and how each was approved.

## Settings

All on Buddy MCP's page:

| Row | What it does |
|---|---|
| App permissions | For each app: **Ask first** asks before Send, Pay, Delete and the like, and is how every app starts. **Smart** has the reviewer AI in Buddy Code check every other tap too. **Trust** works without asking. Also your own lists of buttons that always ask or never do |
| Tools | Switches off single tools, such as taking pictures of the screen |
| Routines | Tasks an agent saved as their steps. Start them from here or from a button on the home screen |
| Ask about each new app | The first time an agent works in an app, you choose its mode |
| Export and import | App permissions, button rules and routines as a file. It also reads those from a backup made in Buddy |
| Is everything ready? | Shows what is missing |

## Disconnect

Tap Buddy Code under **Connected app** in Buddy MCP, then **Remove**. Or tap **Remove pairing** in Buddy Code. Uninstalling either app, or clearing Buddy Code's data, ends the connection too.

## When something doesn't work

| Buddy Code says | What to do |
|---|---|
| Connected, but screen access is off | Open Buddy MCP and tap **Turn on**. Android switches it off when Buddy MCP is force-stopped, for example |
| Buddy MCP isn't answering | Open Buddy MCP once. If it keeps happening, set its battery use to *Unrestricted* in Android's App info |
| Buddy MCP didn't answer. It may not know this copy of Buddy Code | Update both apps. A Buddy Code that someone else built can't connect |
| Buddy MCP doesn't accept Buddy Code any more | The connection was removed there: tap **Connect again** |
| The two apps don't work together in these versions | Update the one it names |
| This app isn't from the Buddy project | Another app says it can lend the screen. Uninstall it if you don't know it |

Some apps hide their content from every other app, such as banking apps and password managers. There the agent sees little or nothing.

Found a way for an app or an agent to get around the approvals? See [SECURITY.md](../SECURITY.md).
