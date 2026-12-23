# Buddy MCP privacy policy

*Last updated: 22 December 2026*

Buddy MCP (`app.buddy.mcp`) is an open-source Android app (Apache 2.0) by Hamdi Ghorbel, from GitHub. It lends the phone's screen to the AI agents in Buddy Code (`app.buddy.code`), another app of the same project on the same phone. This policy says what data it handles, where that data goes and why. The source code is public at https://github.com/ghorbelhamdi/buddy-android, so every statement here can be checked.

## In short

- What Buddy MCP reads on the screen goes to the Buddy Code you connected, on the same phone. From there it goes to the AI provider of the agent that asked for it.
- Buddy MCP has no internet permission. It can't send anything off the phone itself.
- We get nothing: no ads, no analytics, no account.

## Accessibility service

Buddy MCP uses Android's AccessibilityService API to do what an agent in Buddy Code asks for: read what is on the screen, take pictures of it, tap, type, scroll and open apps. It explains this before you turn the service on in Android's settings.

- **When it reads:** while an agent in the connected Buddy Code works on a task that uses the screen. Until you connect Buddy Code, no app gets anything from it.
- **At other times,** as long as the service is on, Android still tells it which app comes to the front, and sends it the notifications and the short messages (toasts) that apps show. Buddy MCP ignores the notifications. It remembers only the app in front and the last toast, in memory and never in its storage. It passes that toast on only if an agent reads the screen within 8 seconds of it.
- **What it reads:** the text, buttons and fields of the apps on the screen, the toasts they show, and pictures of the screen. That can include personal information that shows there, such as messages, names, addresses or order details. After a step it also takes a small picture, which Buddy Code shows under that step in the chat.
- **Where it goes:** to Buddy Code, through a service that Android runs between the two apps on the phone. Buddy Code gives it to the agent, and so to the agent's AI provider (such as Anthropic for Claude Code or OpenAI for Codex). In apps you set to **Smart**, the text on the screen also goes to Claude Code or Codex in Buddy Code, which checks the step. [Buddy Code's privacy policy](https://ghorbelhamdi.github.io/buddy-android/code/privacy.html) says what happens with it there.
- **Before a step that sends, pays or deletes,** you are asked, unless you set the app to **Trust**, allowed the button always, or set the chat or a rule in Buddy Code to go ahead without you.
- **To turn it off:** switch the service off in Android's accessibility settings, or remove the connection in either app.

## Who can use it

Only Buddy Code, and only after you allow it with your fingerprint or PIN (on a phone without a screen lock, with a tap). Android tells Buddy MCP which app sends each request. Any other app gets no answer.

Programs in **Buddy Code's Linux tools** count as Buddy Code: they run as part of it, and Buddy MCP can't tell them apart from it. So your OK covers every command and package that runs there. Agents in a terminal app such as Termux, or on your computers, get the screen only if you turn that on in Buddy Code. What they read then goes to their AI provider.

## What is stored on your phone

In Buddy MCP's private storage:

- **Settings:** the mode you gave each app, the buttons that always ask or never do, and which tools are on.
- **Buttons agents tapped:** the names of the last 150 and their apps, so you can make rules from them. None from incognito chats.
- **Routines:** the name and the steps of each task you had saved, with the buttons it taps and any text it types.
- **The connection:** Buddy Code's package name and certificate, when you allowed it and when it was last used.
- **Approved actions:** the last 50 steps that needed an OK, with the time, the app, the name of the button or a link's site, and how Buddy Code says it was approved. No typed text, and nothing from incognito chats. **Clear** empties the list.

The steps of a chat's last three runs are also kept in memory, so an agent can save them as a routine if you ask. They are gone when Buddy MCP closes or the chat is deleted, and not kept at all for an incognito chat. The screen's text and pictures aren't stored by Buddy MCP.

Uninstalling Buddy MCP deletes all of this. Android's cloud backup is off for it. **Export** writes a file you make yourself to Downloads/Buddy, with App permissions, your button rules and your routines. The connection and the approved actions aren't in it.

## Permissions

| Permission | What it is for |
|---|---|
| Accessibility service | Reading and using the screen, as above. Without it, Buddy MCP does nothing |
| `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS` | The notification with **Stop** while an agent uses the phone, questions that wait for you, and a notice when screen access is off |
| `VIBRATE` | A short buzz with a notification that needs you |
| `USE_BIOMETRIC` | Asking for your fingerprint or PIN before an app may use the screen |
| `HIDE_OVERLAY_WINDOWS` | Keeping other apps' windows off that question |
| Seeing installed apps | Finding apps an agent should open, and Buddy Code. An agent can ask for the list, which then goes to its AI provider |

There is no internet permission, and none for the microphone, the camera, location, contacts, files or your notifications.

## Children

Buddy MCP is for adults. It isn't directed at children.

## Changes and contact

Changes to this policy are published in this file, with their history in the repository. Questions: open an issue at https://github.com/ghorbelhamdi/buddy-android/issues or email duoboard.support@gmail.com.
