# Contributing to Buddy

Thanks for helping. Bug reports, ideas, translation fixes and code are all welcome. For features and bug fixes, please start with an issue: see [Pull requests](#pull-requests).

## Reporting a bug

Open an [issue](https://github.com/ghorbelhamdi/buddy-android/issues/new/choose) with the bug form. The most useful details are your phone and Android version, the agent and model (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral Vibe, Muse Code or Hermes), what you asked, and what happened instead. A screenshot of the chat (open its "N tool calls" line) usually shows where it went wrong.

Found a way for an agent to act without your approval, or to approve for you? Please don't post it publicly: see [SECURITY.md](SECURITY.md).

## Pull requests

Start with an issue. If you'd like to build it yourself, say so there and wait for a "yes" on the issue before opening a pull request. Approvals, the guard, and anything that lets an agent act without the user stay in the project.

- One change per pull request, tested on a phone. Add a short video for anything you can see.
- Every line is reviewed. We may push fixes on top before merging.
- Merged work ships squashed into the next release, with you credited as co-author. GitHub then shows your pull request as closed, not merged: that's normal, your work is in.

Translation fixes can still go straight to a pull request.

## Building

See [For developers](README.md#for-developers) in the README: `./gradlew assembleRelease`, or `./build.sh` right on the phone in Termux.

`bash linux/test/run.sh` feeds recorded runs of each agent (`linux/test/fixtures`) through `linux/buddy-run` and compares the events. CI runs it too.

`APP=<name> ./build.sh` builds one of six apps, and `./gradlew` the same ones (`tools/editions.list` says what goes into each):

- `github`: Buddy as released on GitHub, which updates itself.
- `fdroid`: the same app without the self-updater: F-Droid builds, signs and updates it.
- `play`: Buddy Code, for Google Play.
- `mcp`: Buddy MCP, which lends the phone's screen to Buddy Code ([docs/MCP-PAIRING.md](docs/MCP-PAIRING.md)).
- `watch`: Buddy's app for a watch, from Android 6 on. `tools/api_check.py` fails the build when it calls something a newer Android brought, unless `tools/api-allow.txt` says what keeps older ones from it.
- `watch-play`: the same watch app as a part of Buddy Code, made for Google Play. It has that app's id, name and icon (`watch-app/src/play/res`) and a version code of its own: `VERSION_CODE` plus 1,000,000, since Google Play takes a code only once for phones and watches together. The workflow makes its AAB, `buddy-code-watch-aab`, signed with Buddy Code's upload key.

A `v*` tag makes a GitHub release with `buddy.apk` in it, which Buddy's updater looks for. `buddy-mcp.apk` joins it only when `tools/guard.py mcp --release` passes: that needs the certificate Google Play signs Buddy Code with, in `PLAY_CERT` in `mcp-app/src/main/java/app/buddy/assistant/Edition.java`. Without it, the Buddy MCP of that release wouldn't know the Buddy Code from Google Play. Buddy is released either way.

## Translations

Buddy's English text is in three files: `app/src/main/res/values/strings.xml`, `app/src/screen/res/values/strings_screen.xml` for the code that uses the phone's screen (the screen tools, routines, the pause when you take the phone), and `app/src/full/res/values/strings_full.xml` for what only the full Buddy shows (the bubble, background mode, its updates). Each language has the same three files in its own `values-<code>` folders. `app/src/play/res/values*/strings_code.xml` has Buddy Code's own wording of some of the texts in `strings.xml`, and the few texts only it has; `mcp-app/src/main/res/values*/strings_mcp.xml` has Buddy MCP's own texts, and `watch-app/src/main/res/values*/strings_watch.xml` the watch app's. The first translations were made with AI, so corrections from native speakers are very welcome.

- **Fix a translation:** edit that language's file and open a pull request. If the same text is in `strings_code.xml` too, look at it there as well.
- **Add a language:** copy the six `values` files to `values-<code>` in the same six folders, translate them (leave out entries marked `translatable="false"`) and add the code to `app/src/main/res/xml/locales_config.xml`, so it shows up in Android's per-app language setting. `python3 tools/strings_check.py all` says what is missing. Also list the language's words for buttons that send, pay or delete in the pull request: we add them to the ones Buddy always asks about (`Guard.java`).
- Keep placeholders like `%1$s` and `%2$d` exactly, and escape apostrophes as `\'`.
- New English text goes in `strings.xml`, in `strings_screen.xml` when code in `app/src/screen` uses it and `app/src/main` doesn't, or in `strings_full.xml` when only code in `app/src/full` uses it. Wherever it goes, it needs all the languages at once: `tools/strings_check.py` fails for a text one of them lacks.

## License

Buddy is [Apache-2.0](LICENSE). By opening a pull request you agree that your contribution is released under the same license.

## Project layout

`app/src/full` holds what only the full Buddy has: the bubble, background mode, its updater and the switch for phone control. `app/src/screen` holds the code that reads and uses the phone's screen; the full Buddy and Buddy MCP compile it, Buddy Code doesn't. `tools/editions.list` says which app is made from which folders. So code in `app/src/main` can't use a class of the other two, and code in `app/src/screen` can't use one of `app/src/full` (`tools/check.sh all` compiles every app). What `app/src/screen` needs from the app around it, it asks `ScreenHost`; `tools/boundary.sh` fails when it names one of Buddy's core classes instead. All of it can use `Edition`, which every app has its own copy of.

| Path | What it is |
|---|---|
| `app/src/screen/java/app/buddy/assistant/ScreenService.java` | The accessibility service without Buddy around it: windows, gestures, the screen tools, the in-control chip, the pause when you take the phone |
| `.../ScreenHost.java` | What the screen code asks of the app it is in: approvals, the chat's name, its hidden screens |
| `.../ScreenTools.java`, `ScreenGuard.java` | The phone tools that use the screen, and the checks on what a tap would hit |
| `.../AutoPause.java`, `Marks.java`, `ControlIndicator.java`, `KeepAwake.java` | Pausing when you take the phone back (a touch, a call), the marks `point_out` draws on the screen, the in-control chip, and keeping the screen on meanwhile |
| `.../Routines.java`, `RoutinesActivity.java`, `HomeShortcuts.java` | Tasks saved as their steps, their screen, and their buttons on the home screen |
| `app/src/full/java/app/buddy/assistant/BuddyService.java` | The full Buddy's service, built on `ScreenService`: the bubble, sign-in codes read from the screen, switching phone control on and off |
| `.../Bubble.java` | The floating bubble and its chat panel |
| `app/src/main/java/app/buddy/assistant/Tools.java` | The phone tools: the list and the checks every call goes through |
| `.../McpServer.java` | Minimal MCP server (streamable HTTP, JSON responses) |
| `.../MainActivity.java`, `ChatActivity.java`, `MonitorActivity.java`, `SetupActivity.java` | Chats, a chat, Sessions, Settings |
| `.../OnboardingActivity.java` | First-run setup guide |
| `.../ChatHub.java`, `Sessions.java` | Chat state shared by the app and the bubble |
| `.../Rules.java`, `RulesActivity.java`, `NotificationWatcher.java`, `Triggers.java`, `Waiting.java`, `WaitingActivity.java` | Notification rules: the rules and their screen, notification access, the runs they start, and the replies waiting for your OK |
| `.../Ui.java`, `Theme.java` | Components and the light/dark/accent theme |
| `.../Linux.java` | Buddy's Linux: downloads Alpine and runs commands through proot |
| `.../LinuxRuns.java` | Ends what Buddy keeps running in its Linux: the Remote Control session, the Codex session, the SSH server |
| `.../Helper.java` | Runs `buddy-run` inside Linux and keeps its files up to date |
| `.../Account.java`, `SignInActivity.java` | Install, one-tap sign-in and status for Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot and Pi |
| `.../RemoteSession.java` | The Remote Control session |
| `.../CodexRemote.java` | The Codex session: runs `linux/codex-remote` and passes on pairing requests |
| `.../Storage.java`, `StorageActivity.java`, `Maintenance.java`, `CachePolicy.java` | What Buddy keeps on the phone and its page; the automatic cleanup's daily job, and which files it may remove |
| `.../MemoryActivity.java`, `Hindsight.java`, `HindsightWire.java`, `Dream.java`, `DreamWork.java` | Settings → Memory: the user's own Hindsight server, with what goes there and what never does; and Dream, the job at night in which a model on the phone picks what to remember |
| `.../SshServer.java` | SSH from Termux: the server in Buddy's Linux and the one-time code that lets a key in |
| `app/src/main/res/values/strings.xml` | The texts every app can show, in English; `values-<language>/` holds the translations |
| `app/src/screen/res/values/strings_screen.xml` | The same for the texts of the code in `app/src/screen` |
| `app/src/full/res/values/strings_full.xml` | The same for the texts only the full Buddy shows |
| `app/src/play/res/values/strings_code.xml` | Buddy Code's own wording of some of the texts in `strings.xml`, and the few texts only it has |
| `mcp-app/` | Buddy MCP, the app that lends the phone's screen to Buddy Code: its accessibility service (`McpAccessService`), what the screen code asks of it (`McpScreenHost`), the checks around every call of a screen tool (`McpCalls`), the service Buddy Code binds (`McpToolService`, `McpHandler`, `McpSession`), the question whether Buddy Code may use the screen and what the user answered (`McpPairActivity`, `Pairs`, `PairBook`), its cards, notices and the pause pill, its page and its texts. It compiles `app/src/main` too but starts none of the core: `BuddyCore.get()`, `ChatHub.get()` and `Linux.root()` throw there. `BUDDY_DEBUG=1 APP=mcp ./build.sh` builds it debuggable, with "Try it" on its page to run the screen tools without another app; never release that one |
| `watch-app/` | Buddy's app for a watch, a window to the chats on the phone over Bluetooth: its own screens (`Wear...`) and texts. It compiles nothing of Buddy but `app/src/watch`. `BUDDY_DEBUG=1 APP=watch ./build.sh` builds it debuggable and adds `watch-app/src/debug`; never release that one |
| `app/src/watch/java/.../WatchWire.java` | What a watch and the phone say to each other: pairing, the proof of the key, sealed frames. Both sides are in it, without Android, so `tools/watch-wire-test.sh` runs them against each other |
| `app/src/pair/java/...` | What both ends of the service between Buddy Code and Buddy MCP use: the messages (`McpProtocol`), sending and receiving them (`McpPipe`, `McpOutbox`, `McpBody`, `McpBinder`) and who may send one (`CallerRules`). `tools/stranger-app.sh` builds a test app that tries the service as an app Buddy MCP doesn't know |
| `app/src/play/java/.../McpLink.java`, `CallTable.java`, `McpWire.java`, `ScreenAppRow.java` | Buddy Code's end of that service: finding the app that lends the screen by what its service does (never by its package name; `tools/guard.py` checks that), the connection, what waits for an answer, what is said, and its row in Settings and Check Buddy |
| `app/src/play/java/.../ReportSheet.java`, `report-endpoint/` | Buddy Code's Report under a reply, and the small server function that takes the reports |
| `docs/GUIDE-CODE.md`, `docs/PRIVACY-CODE.md` | Buddy Code's guide and privacy policy; `tools/site_pages.py` makes the public pages from them |
| `docs/MCP-PAIRING.md`, `docs/PRIVACY-MCP.md` | Buddy MCP's guide and privacy policy, which its About opens |
| `app/fastlane/`, `mcp-app/fastlane/` | What F-Droid shows about Buddy, and about Buddy MCP: texts, pictures and `changelogs/<version code>.txt`. Each app's is in its own folder, as F-Droid would show one at the top of the repository for both |
| `play/listing/`, `docs/play-declarations.md` | What Google Play shows and asks about Buddy Code |
| `app/src/main/jniLibs/arm64-v8a/` | proot and its libraries (see [third_party](third_party/README.md)) |
| `linux/buddy-run` | Runs the agent with the phone tools and streams events back |
| `linux/codex-remote` | Codex's app-server with remote control and the phone tools; makes pairing codes in the same proot |
| `linux/system-prompt.md`, `lite-prompt.md`, `browser-prompt.md` | Buddy's instructions for the agents, with a mark where a part goes in (`PromptParts.java`): `app/src/screen/res/raw/screen_prompt.md` while agents can use the phone's screen, `app/src/full/res/raw/full_prompt.md` for what only the full Buddy has. `tools/prompt-diff.sh <commit>` shows what a change does to what agents are told |
| `linux/android-app/` | The skill for building Android apps: toolchain setup and `build-apk.sh`. How the app gets installed is each app's own: `app/src/full/assets/linux-edition/`, `app/src/play/assets/linux-edition/` |
| `app/src/main/assets/linux` | Symlink to `linux/`, so the helper ships inside the APK |
