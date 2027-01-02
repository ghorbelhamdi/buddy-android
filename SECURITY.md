# Security

Buddy lets AI agents use your phone, so its approval rules are its most important part: an agent must not send, post, buy, pay or delete anything without your OK on Buddy's card.

## Reporting a vulnerability

Found a way for an agent to act without your approval, to approve for you, or to reach Buddy's phone tools without its token? Please don't post it publicly. Use [private vulnerability reporting](https://github.com/ghorbelhamdi/buddy-android/security/advisories/new) instead.

Helpful details: which app (Buddy, Buddy Code or Buddy MCP), its version and where it is from, the agent and model, what you asked, and the steps that let the agent get around the approval.

## What counts

- An agent (or a web page, message or notification it reads) gets a risky action done without an approval card, or with an approval meant for something else.
- Another app on the phone uses Buddy's phone tools server (127.0.0.1:8765) or its events without the per-install token.
- A notification rule's run acts outside what its rule allows.
- Private data (chats, screen text, sign-ins) leaves the phone other than to the AI service you chose or a server you entered yourself.

The files that decide what an agent may do without asking are `Guard.java`, `ScreenGuard.java`, `Reviewer.java`, `Approvals.java`, the approval cards (`Cards.java` and the classes built on it), and the agents' instructions: `linux/system-prompt.md` with `app/src/screen/res/raw/screen_prompt.md`.

## Supported versions

Only the latest release: of Buddy on GitHub and F-Droid, of Buddy Code on Google Play and of Buddy MCP on GitHub.
