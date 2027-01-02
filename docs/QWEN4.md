# Run Qwen4 on your phone

Buddy can run **Qwen4 35B-A3B** on the phone itself. Nothing you type or show it leaves the phone (unless you turn on Hindsight, which sends your messages to your own server), and it works in airplane mode. It can use your apps, run commands and build small Android apps. It's much slower than an agent in the cloud, so it's for when you want to stay offline or private, not for speed.

## Before you start

| | |
|---|---|
| **Phone** | Tested on a Snapdragon 8 Gen 3 with 16 GB of memory only. Others can try it: Buddy says so before the download |
| **Storage** | 31 GB, and half a GB to spare |
| **Memory** | About 6 to 7 GB while it runs, depending on what is free |
| **Buddy** | 2.9.0 or newer from [GitHub](https://github.com/ghorbelhamdi/buddy-android/releases/latest). F-Droid's version comes without Qwen4 |
| **OpenCode** | Installed in Buddy: it's the agent that works with on-phone models. Its free install is in Settings → Agents and models |

## Set it up

1. Open **Settings → Agents and models → Add a connection → This phone**, where the models are listed.
2. Find **Qwen4 35B-A3B** and tap **Get** (**Download** in older versions). Use Wi-Fi: it's 31 GB. If the download stops, tap it again and it goes on from there.
3. Leave **Runs on** at **Auto**.
4. Tap **Preload** on Qwen4 in the list and pick the kind of chat you want: **Phone chats** to use your apps, **Chats with Linux tools** to also run commands and build apps. This takes a few minutes, once. Without it, the first answer takes that long instead.

## Use it

1. Start a **new chat with OpenCode**.
2. Tap the model's name in the message box and pick **Qwen4 35B-A3B** under **On this phone**.
3. To build apps or run commands, turn on **Linux tools** with the **Linux** pill under the chat's title.
4. Ask for one thing at a time, and say exactly what you want. These work well:
   - *Turn airplane mode on*
   - *Make a GIF from this video* (with the video attached and Linux tools on)
   - *Build an Android app with a dice that you can roll* (Linux tools on)

The card in the chat shows what it's doing: how much of your request is read, the speed, the time left and the phone's temperature. If you stop it while it reads and send the same message again, it goes on from where it was.

The very first app you build needs the internet once, to fetch the build tools.

## What to expect

On the phone above, it reads about 55 tokens a second (58 at best) and writes 9 (13 at best). Each step of a task is a bit of reading and a bit of writing, so a step takes from a few seconds to half a minute. Turning on airplane mode took about two minutes, and building, installing and testing a small app about five.

- It reads text only. It can work with a picture or a video through tools such as ffmpeg, but can't see what's in it.
- It makes more mistakes than the big cloud models, above all in long tasks.
- Approvals work as with any agent: Buddy still asks before it sends, buys or deletes.

## Make it faster

- **Keep the phone cool.** It slows down near the temperature set under **How warm the phone may get** and pauses there. Take it out of its case and off the charger.
- **Don't lock the phone while it works.** A locked phone slows itself down, and Qwen4 with it. **Keep the screen on while Qwen4 works**, on the same page, sees to that.
- **Close other apps**, or use **Free memory** on the same page (it needs background mode).
- **Leave "Think before answering" off.**
- **Start a new chat for a new task.** A long chat is more to read.

## If something goes wrong

| What you see | What to do |
|---|---|
| It doesn't start, or runs very slowly | The phone's GPU may not be able to run it. Try **Runs on → GPU** to see the reason instead of the slower CPU |
| "The phone is too hot to run a model now" | Let it cool for a few minutes |
| Android closes Buddy or other apps | Too little memory: close other apps, or use Free memory |
| "The preload didn't finish" | The reason stands beside it. Tap Preload again |
| It says a tool or file isn't there | Check that Linux tools are on in this chat |

To remove it, tap **Remove** on its card in Models on this phone. A download that was stopped has its own button there.

**Tried it on another phone?** [Tell us how it went](https://github.com/ghorbelhamdi/buddy-android/issues/new), with the phone, its chip and memory, and the speed the card showed. It helps whether it worked or not.

## How it works

Qwen4 35B-A3B is made of many small parts ("experts"), and each word needs only a few of them. [Buddy Engine](https://github.com/ghorbelhamdi/buddy-engine) runs the rest of the model on the phone's GPU, keeps the most used experts in memory and reads the others from storage as they're needed. That's how a 31 GB model runs in about 6 to 7 GB. It's open source, and can be used without Buddy.
