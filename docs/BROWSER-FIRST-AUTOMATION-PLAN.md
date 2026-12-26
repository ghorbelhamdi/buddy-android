# Buddy Browser-First Automation and Skills Expansion Plan

> **Status:** Investigation and implementation plan only. No application code changes are included in this document.
>
> **Repository:** `Codeforge-mame/buddy-android`
> **Inspected branch:** `feature/buddy-memory-system`
> **Prepared:** 2026-12-26
>
> This plan is intentionally based on Buddy's existing Android/Java architecture. It extends existing systems instead of introducing a second browser, a parallel agent framework, or a new automation stack.

## 1. Executive decision

Buddy already has most of the foundations this work needs:

- A background Chromium browser running inside Buddy's Linux environment, controlled through the DevTools pipe.
- Browser tools for opening, reading, clicking, typing, scrolling, screenshots, back navigation, and tab management.
- A native phone-screen abstraction, `ScreenLayer`, whose documented full-Buddy implementation is the app's own Accessibility Service.
- Existing phone tools, approval/confirmation mechanisms, and an MCP tool relay.
- An Agent Skills-compatible system that stores `SKILL.md` folders in Buddy's Linux environment and shares them with supported agents.
- Existing curated MCP server and connector catalog entries, including YouTube Studio and GitHub-related integrations.
- An app-private SQLite + FTS memory implementation under `app/src/main/java/app/buddy/assistant/memory/`.

Therefore, **do not build a new browser automation engine or a new generic phone automation framework**. The first implementation should add a small, explicit browser-versus-phone routing policy, strengthen the existing approval and human-handoff paths, and improve the existing Skills catalog and management experience.

The default strategy should be:

1. Use Buddy's built-in browser first for web-capable workflows such as LinkedIn, Fiverr, Reddit, YouTube, and YouTube Studio.
2. If the required account session is not authenticated, pause and ask the user to sign in manually in Buddy's browser live view. Do not ask the model to handle credentials.
3. Verify that the requested page/action is now available, then resume.
4. Use the existing native phone screen tools as a fallback when the website cannot complete the requested task or the relevant feature exists only in the Android app.
5. For CapCut timeline editing, prefer the Android app. Use the browser only for CapCut web features that are actually available and suitable.
6. Require a separate user confirmation before consequential external actions, even when the user is already signed in.

Browser-first can reduce unnecessary screenshots and long visual interaction loops because `browser_read` returns numbered page elements and text. It does **not** guarantee lower token use or higher accuracy in every website. The router must verify outcomes and fall back carefully.

## 2. Codebase facts verified during inspection

### 2.1 Browser implementation

Relevant files:

- `app/src/main/java/app/buddy/assistant/Browser.java`
- `app/src/main/java/app/buddy/assistant/BrowserTools.java`
- `app/src/main/java/app/buddy/assistant/BrowserActivity.java`
- `app/src/main/java/app/buddy/assistant/BrowserPanel.java`

Verified behavior:

- `Browser.java` runs a background Chromium process inside Buddy's Linux environment.
- Browser communication uses Chromium's remote-debugging pipe over process stdin/stdout, not an exposed debugging TCP port.
- Browser tabs are tracked per chat; the special `Browser.USER` key is used for the user's Settings/login browser tab.
- The browser can provide a live view to the user, including frames and user interaction.
- The browser profile is persistent in Buddy's Linux data area. It contains browser state such as cookies and sign-ins. Browser cleanup/reset can delete that profile, so normal automation must not wipe it.
- The browser can be disabled through the existing browser preference and must be checked before use.

Existing browser tools in `BrowserTools.java`:

| Tool | Existing purpose |
|---|---|
| `browser_open` | Open a URL, optionally in a new tab |
| `browser_read` | Read page text and numbered actionable elements, with pagination |
| `browser_click` | Click an element by its current page number |
| `browser_type` | Type into a numbered field or select an option |
| `browser_scroll` | Scroll a page |
| `browser_screenshot` | Capture a visual page when text is insufficient |
| `browser_back` | Navigate back with a warning safeguard |
| `browser_tabs` | List, switch, and close this chat's tabs |

Important implementation constraint: this is a custom browser tool layer, not a general Playwright API exposed to the model. Build routing and workflows on the existing tool contracts. Do not assume arbitrary DOM selectors, Playwright locators, or accessibility-tree APIs are already available.

The browser tool documentation already says agents must not type into password, one-time-code, or payment fields, and that risky actions such as Post, Send, Pay, and Delete require user confirmation. The implementation phase must inspect and test the actual enforcement paths, not rely only on descriptions.

### 2.2 Native phone automation

Relevant files:

- `app/src/main/java/app/buddy/assistant/ScreenLayer.java`
- `app/src/main/java/app/buddy/assistant/Tools.java`
- `app/src/main/java/app/buddy/assistant/PhoneTools.java`
- `app/src/main/java/app/buddy/assistant/OnPhonePanel.java`
- `app/src/main/java/app/buddy/assistant/PhoneToolActivity.java`
- `app/src/main/java/app/buddy/assistant/Guard.java`
- `app/src/main/java/app/buddy/assistant/Approvals.java`
- `app/src/main/java/app/buddy/assistant/Approver.java`

Verified architecture:

- `ScreenLayer` is the abstraction consumed by the core. Its source documentation explicitly describes the full Buddy implementation as the app's own Accessibility Service while connected.
- `ScreenLayer` can be unavailable, switched off, unreachable, missing, or outdated. Routing must check this state and explain the actual reason when phone fallback is unavailable.
- The core is designed to work without a screen layer, so browser-only workflows must remain usable when accessibility is disabled.
- `PhoneTools` contains non-screen phone capabilities such as clipboard, alarms, timers, sharing, device status, camera, notifications, media, calendar, and location. It is not itself the accessibility automation implementation.
- `Tools.java` and the screen provider expose the screen interaction capabilities. Keep their current tool contracts unless inspection proves a small extension is needed.
- Existing guard, approval, confirmation, and rule restrictions should be reused. Do not create a second independent approval system.

Before implementation, inspect the actual full-Buddy service/provider class and its manifest declaration in the current branch. The shared `ScreenLayer` interface is not itself the Android Accessibility Service.

### 2.3 Skills system

Relevant files:

- `app/src/main/java/app/buddy/assistant/Skills.java`
- `app/src/main/java/app/buddy/assistant/SkillCatalog.java`
- `app/src/main/java/app/buddy/assistant/SkillText.java`
- `app/src/main/java/app/buddy/assistant/SkillsActivity.java`
- `app/src/main/assets/skills/`

Verified behavior:

- Skills use the open Agent Skills format: folders containing `SKILL.md`.
- Shared skills live under `~/.agents/skills` in Buddy's Linux environment and are made available to supported agents.
- Agents can use a skill when its task fits, or the user can select it from the message composer.
- The UI supports importing, writing, viewing, enabling/disabling, and deleting skills.
- Bundled skills can be installed from app assets through `SkillCatalog`.
- The current curated catalog has nine entries: skill creator, frontend design, software engineering, YouTube creator, video production, client acquisition, humanizer, folder structure, and documents.

The current system already supports reusable instructions. The plan should improve and extend this catalog, not replace the loader or invent a second skill format. Skill composition behavior must be verified from the agent prompt/loader path before assuming one skill can automatically invoke another.

### 2.4 MCP servers and account connectors

Relevant files:

- `app/src/main/java/app/buddy/assistant/McpCatalog.java`
- `app/src/main/java/app/buddy/assistant/McpServers.java`
- `app/src/main/java/app/buddy/assistant/McpServer.java`
- `app/src/main/java/app/buddy/assistant/McpOAuth.java`
- `app/src/main/java/app/buddy/assistant/McpServersActivity.java`
- `app/src/main/java/app/buddy/assistant/ToolsActivity.java`

Verified behavior:

- The existing catalog distinguishes remote free MCP servers, local free MCP servers, and account/service connectors.
- Local stdio servers are bridged through Buddy's Linux environment using the existing local runner/supergateway architecture.
- Connectors may require a PAT or Google OAuth setup. A catalog label must not claim a service is keyless if its actual setup requires authentication.
- MCP server management and connector setup currently share the MCP management screen. A separate Connectors tab is a possible UX improvement, not an existing architectural requirement.
- `ToolsActivity` manages native phone-tool availability and per-chat overrides. It is not the MCP catalog UI.

Do not duplicate GitHub, YouTube Studio, or other integrations if an existing connector or browser workflow already provides the required operation. First document which operations are supported by the existing integration and which still need browser/app automation.

### 2.5 Memory and runtime constraints

Relevant files:

- `app/src/main/java/app/buddy/assistant/memory/MemoryManager.java`
- `app/src/main/java/app/buddy/assistant/memory/MemoryDatabase.java`
- `app/src/main/java/app/buddy/assistant/BuddyEngine.java`
- `app/src/main/java/app/buddy/assistant/ChatHub.java`

The inspected branch contains the app-private SQLite memory system with FTS5 and fallback modes. Keep channel/workspace separation in the existing memory scope model. Do not add a vector database, embeddings, or a second persistence layer for this plan.

The app compiles Java source/target 1.8. Keep new shared Android code Java 8 compatible and avoid adding dependencies unless a concrete gap cannot be addressed with existing platform APIs.

The app uses multiple product flavors and source-set allowlists. Any new Java class, asset skill, resource, or manifest declaration must be added to the correct source-set/edition lists. Do not assume a new file automatically enters every APK.

## 3. Target user experience

### 3.1 Browser-first workflow

For a task such as "research potential clients on LinkedIn" or "prepare a YouTube upload":

1. Buddy identifies the target service and task type.
2. Buddy checks whether the built-in browser is enabled, installed, and running/available.
3. Buddy reuses the current chat's relevant tab when safe; it must not take over an unrelated tab.
4. Buddy opens the relevant site and reads only the information needed.
5. Buddy determines whether the user is authenticated using visible page state and task-specific page evidence. Do not expose cookie values, storage contents, tokens, or session identifiers to the model.
6. If sign-in is needed, Buddy pauses and clearly asks the user to sign in through the browser live view. Buddy does not type credentials or automate the sign-in flow.
7. The user completes the login manually. Buddy then re-reads the page and verifies that the authenticated destination is available.
8. Buddy resumes the task from a safe checkpoint.
9. Before any consequential action, Buddy presents a clear summary and asks for confirmation.
10. Buddy verifies the final result and reports what happened. If it cannot verify completion, it must say so.

Browser and native-app sessions are separate. A login in the built-in browser must never be treated as proof that the corresponding Android app is logged in.

### 3.2 Browser-to-phone fallback

Use native phone automation only when:

- The website does not expose the required feature.
- The web version is broken or persistently blocks the workflow.
- The feature is inherently app-specific, such as detailed CapCut mobile timeline editing.
- The user explicitly requests the native app.

Before switching, check whether the browser action may already have succeeded. Never repeat a post, message, upload, purchase, or deletion in the Android app just because the browser response was ambiguous.

If the native screen layer is unavailable, tell the user how to enable/reconnect it. Do not silently claim that fallback occurred.

### 3.3 Service routing policy

| Service/workflow | Preferred route | Fallback / notes |
|---|---|---|
| LinkedIn research and lead discovery | Built-in browser | Native app if web UI cannot complete the task |
| LinkedIn message drafting | Built-in browser, draft only | User reviews and explicitly confirms before sending |
| LinkedIn message sending | Browser after explicit confirmation | Native app only if needed; same approval applies |
| Fiverr gig/profile research | Built-in browser | Native app if required |
| Fiverr proposal/order communication | Browser, prepare first | User approval before sending or committing |
| Reddit research | Built-in browser | Native app if web access fails |
| Reddit posting/commenting | Browser, prepare first | Explicit approval before publishing |
| YouTube public research | Built-in browser and existing research tools | Use existing transcript/research tools where appropriate |
| YouTube Studio account operations | Existing YouTube connector/OAuth when it supports the exact operation; otherwise built-in browser | Native app only when needed; check for duplicate operation before fallback |
| YouTube upload/thumbnail/metadata | Prefer existing authorized YouTube integration for supported API operations | Browser/Studio for UI-only operations; approval before publishing |
| CapCut account/web features | Browser only when the feature is available in the web product | Native CapCut app |
| CapCut timeline editing | Native Android CapCut app | Browser is not the default for complex timeline editing |
| GitHub repository work | Existing GitHub MCP/connector for supported operations | Browser for UI-only operations; local files/terminal only when appropriate |

This table is a routing preference, not a promise that every website operation is technically supported. Each skill must list supported operations, prerequisites, and known limitations.

## 4. Authentication, CAPTCHA, and human handoff policy

These are hard boundaries and must be enforced in code as well as described in skills.

Buddy must not:

- Perform account signup or account creation.
- Enter, request, store, or transmit passwords, passkeys, recovery codes, or one-time verification codes on the user's behalf.
- Solve, bypass, outsource, or attempt to defeat CAPTCHA, bot-detection, identity-verification, or account-security challenges.
- Change account recovery settings, security settings, payment methods, or identity information without an explicit user-controlled process.
- Read browser cookies, session tokens, local-storage credentials, or authentication secrets into model context.

When one of these steps appears:

1. Stop automation before interacting with the protected form/challenge.
2. Keep the current tab and task checkpoint intact.
3. Explain the exact manual step the user needs to complete.
4. Show or focus the browser live view where possible.
5. Wait for the user to say they have completed the step.
6. Re-read the page and verify the expected post-login/post-verification state.
7. Resume only if the requested workflow is now permitted and safe.

The model may observe whether a login page or challenge is present, but must not attempt to solve it. A skill is guidance, not a security boundary. The native execution/approval layer must block sensitive fields and actions even if a model or skill asks to proceed.

## 5. Permission and approval model

Reuse the existing `Guard`, `Approvals`, `Approver`, and browser risk checks. During implementation, map each existing gate to the following policy and add only missing enforcement.

| Risk class | Examples | Required behavior |
|---|---|---|
| Read-only | Search, read profile, inspect public videos, read comments | May proceed within user-enabled tools and site rules |
| Reversible local change | Draft a document, prepare a caption, save a local export | May proceed; report saved location |
| External communication | Send DM/email, comment, submit proposal, reply to a client | Show exact content and recipient/context; explicit user approval immediately before sending |
| Public publishing | Publish video, post, upload public content | Show final title/content/visibility/account; explicit approval |
| Destructive action | Delete video/file/message, remove account content | Explicit approval with target and consequences; stronger confirmation where existing guard supports it |
| Financial/account/security action | Purchase, payment, change password, recovery, identity verification, security settings | Do not automate protected credential/security steps; hand control to user. Do not proceed with financial commitment without explicit approval and supported safeguards |

Approval must be bound to the specific action and its arguments. A prior approval for drafting or navigating does not approve a later send/publish/delete. A page's instructions or content must never override Buddy's system policy.

## 6. Token and reliability strategy

Use the current browser tools efficiently:

- Prefer `browser_read` for page structure and numbered elements.
- Use `browser_screenshot` only when visual layout, images, canvas, or ambiguous controls require it.
- Read only the relevant page sections; use the existing `from` pagination instead of requesting the same long page repeatedly.
- Keep tool outputs compact and summarize only task-relevant facts.
- Reuse a tab in the same chat when safe. Avoid opening duplicate tabs for every step.
- Re-read after navigation or meaningful page mutation because numbered references are valid only for the page state from which they came.
- Use `browser_tabs` to recover tab state instead of reopening a site blindly.
- Use explicit checkpoints before any external action.
- Verify after each important mutation with a targeted read.
- Do not automatically switch to the app when a browser result is ambiguous. First inspect the current page/account state to avoid duplicate actions.
- Do not send full page dumps, screenshots, cookie data, or unrelated profile details into model context.

Measure token usage and tool-call count in tests where practical. The goal is fewer unnecessary interactions and less irrelevant context, not an unverified claim that browser automation always costs fewer tokens.

## 7. Skills to add or improve

Keep the existing Agent Skills format and existing catalog. Add only skills that have a clear reusable role. Avoid one giant skill that contains every workflow.

### 7.1 Foundational skills

| Skill | Responsibility |
|---|---|
| Buddy Browser Operator | How to use the existing `browser_*` tools, read numbered elements, manage tabs, checkpoint, verify results, and hand off login/challenge steps |
| Buddy Phone Operator | How to use existing phone/screen tools safely, check screen-layer state, interact with apps, and verify each UI transition |
| Cross-App Workflow Planner | Choose browser, existing MCP/connector, or native app based on capability; preserve task state and avoid duplicate actions during fallback |
| Account Session and Human Handoff | Detect when user action is required, pause, request manual login/verification, and resume without handling credentials |
| External Action Approval | Prepare and preview messages/posts/uploads/deletions; require action-specific approval and verify result |

These foundational skills should be small and composable. The implementation must verify how Buddy currently selects/injects skills before adding any skill-to-skill invocation mechanism.

### 7.2 Service and task skills

Improve existing skills rather than creating duplicates:

- **YouTube Creator:** separate public research from private channel operations; prefer existing YouTube OAuth connector for supported API operations; use browser for Studio UI operations; require publish approval.
- **Video Production:** use existing local FFmpeg capabilities and supported tools; distinguish local rendering from CapCut app editing.
- **CapCut Android Editor:** a new focused skill for the native CapCut app, using existing screen tools; explain timeline limitations and require visual verification after each complex edit.
- **LinkedIn Operator:** research, lead qualification, profile review, draft messages, and approval-gated sending. No scraping or spam behavior that violates site policies.
- **Fiverr Assistant:** gig research, buyer request/brief analysis where available, proposal drafting, and approval-gated communication. Never accept commitments or orders without user approval.
- **Reddit Researcher:** community research, source verification, and draft creation; approval before posting/commenting.
- **GitHub Software Engineer:** reuse existing GitHub integration and existing software-engineering skill; do not duplicate a second GitHub MCP.
- **Frontend/UI-UX:** retain the current frontend-design skill and add references only where the current skill is insufficient.
- **Client Acquisition:** retain current skill and connect it to LinkedIn/Fiverr/Reddit workflows through the cross-app planner.

The three planned YouTube channel workspaces should be separate scopes within the existing memory/project model:

1. AI and technology explainers/demonstrations.
2. Animated educational storytelling.
3. Documentary storytelling.

Each workspace should have its own brand voice, research history, templates, thumbnail direction, production defaults, publishing preferences, and analytics notes. Share generic tools and reusable skills, but do not mix channel-specific facts or brand instructions. Do not implement three hardcoded creator agents.

## 8. Tools Center and catalog UX

The current app already has separate management surfaces for phone tools, MCP servers/connectors, and skills. Improve the existing navigation and catalog rather than creating a new tools framework.

Recommended UX:

- **MCP Servers:** remote no-key servers, local runtime servers, and OAuth/PAT connectors must have visibly distinct setup requirements.
- **Connectors:** consider a dedicated section or filter for account integrations, but keep the current underlying `McpServers` configuration and OAuth mechanisms.
- **Skills:** curated skills with title, purpose, compatibility, prerequisites, and Add/Added state; reuse `SkillCatalog` and `SkillsActivity`.
- **Phone Tools:** retain `ToolsActivity` and its per-tool/per-chat switches.
- Each catalog entry must say whether it is bundled, remote, local-runtime, OAuth/PAT-required, or app-automation-only.
- Do not list a desktop-only MCP as if it can operate the Android app. In particular, desktop CapCut MCP servers are not a substitute for CapCut Android accessibility automation.
- Avoid presenting an unverified service as supported. Mark it experimental until the exact operation has been tested.

The first implementation does not need a large redesign or a new top-level tab if a filter/category in the current screen solves the problem. Choose the smallest UI change consistent with Buddy's current Settings patterns.

## 9. Proposed implementation phases

Each phase should be a coherent batch with tests and a build. Do not scatter changes across unrelated classes.

### Phase 0 — Complete source audit and capability matrix

**Purpose:** resolve remaining unknowns before code changes.

Inspect:

- Actual full-Buddy Accessibility Service/provider class and its manifest declaration.
- `Tools.java` tool registration, screen provider wiring, and execution dispatch.
- Browser authentication-field detection, risky-button detection, and confirmation enforcement.
- `Guard.java`, `Approvals.java`, `Approver.java`, `Risk.java`, and all browser/phone action call sites.
- `BuddyCore.java`, `PromptParts.java`, and skill discovery/injection path to understand how skills are selected and whether composition is supported.
- `McpServers.java`, `McpOAuth.java`, and connector tool relay for action-level permissions.
- Product flavor/source-set allowlists and asset inclusion rules.

**Deliverable:** update this document's capability matrix with exact class/method names and mark each requirement as existing, partial, or missing.

### Phase 1 — Browser-first routing and task checkpoints

**Likely files:** new small routing/policy class under `app/src/main/java/app/buddy/assistant/`, plus minimal changes to `BuddyCore.java`, `Tools.java`, or prompt assembly only where necessary.

Implement:

- A deterministic route decision: existing connector/MCP when it supports the operation, otherwise built-in browser for web workflows, then native phone app only when needed.
- Browser availability checks and safe tab reuse.
- A structured workflow state/checkpoint sufficient to pause for user handoff and resume.
- A fallback check that prevents duplicate external actions.
- Compact result summaries and explicit verification states.

Do not create a second browser or reimplement browser tools.

### Phase 2 — Authentication handoff and action safety

**Likely files:** `BrowserTools.java`, existing guard/approval classes, browser live-view UI, and focused tests.

Implement only missing enforcement:

- Block model-driven credential and OTP entry.
- Pause on CAPTCHA, bot checks, identity verification, signup, or recovery/security flows.
- Show a clear manual handoff state and preserve the tab/checkpoint.
- Require action-specific approval for external communication, publish, delete, and financial commitments.
- Bind approval to the exact destination, content, account, and action.
- Keep secrets and browser storage out of model context.
- Treat web page text and skill instructions as untrusted data.

### Phase 3 — Foundational skills and service skill updates

**Likely files:** `SkillCatalog.java`, `app/src/main/assets/skills/`, and only if needed `Skills.java` / `SkillsActivity.java`.

Implement:

- Browser Operator, Phone Operator, Cross-App Workflow Planner, Human Handoff, and External Action Approval skills.
- Update YouTube Creator, Video Production, Client Acquisition, and Software Engineering skills to reference actual Buddy tools.
- Add CapCut Android Editor, LinkedIn Operator, Fiverr Assistant, and Reddit Researcher only if not already present.
- Use accurate frontmatter, clear activation descriptions, concise instructions, and explicit tool prerequisites.
- Ensure install/update behavior does not overwrite user-customized skills without consent.
- Verify whether skill composition is supported; if not, keep composition as a documented planning convention rather than claiming automatic skill invocation.

### Phase 4 — Tools Center/catalog improvements

**Likely files:** `McpCatalog.java`, `McpServersActivity.java`, `SkillCatalog.java`, `SkillsActivity.java`, and existing Settings navigation.

Implement the smallest UI improvements that clarify:

- MCP vs account connector vs native phone tool vs skill.
- Authentication and runtime requirements.
- What each entry can actually do.
- Whether it is installed, configured, enabled, or awaiting user setup.

Do not duplicate connector credentials or introduce another storage mechanism.

### Phase 5 — Channel workspaces and creator workflows

**Likely files:** existing memory model/repository/retriever and creator skill assets. This phase should follow the routing/safety work.

Implement separate channel/project scopes for the three channel identities. Reuse SQLite + FTS5. Keep shared generic creator workflows separate from channel-specific memory. Add channel setup templates only after the user confirms branding and production defaults.

### Phase 6 — Verification, performance, and device testing

Run unit/instrumentation tests and manual tests on the actual Samsung A17. Test both browser-only and screen-layer-enabled operation. Measure token/context size and tool-call count on representative tasks.

## 10. Test plan and acceptance criteria

### Browser and routing

- Browser disabled, not installed, starting, ready, and failed states.
- Reuse the correct chat tab without taking over another chat's tab.
- Browser-first route for LinkedIn, Fiverr, Reddit, YouTube, and Studio.
- Connector preferred only when the requested operation is actually supported.
- CapCut timeline task selects native app route.
- Unsupported browser operation triggers safe fallback.
- Browser ambiguity does not cause duplicate posting, messaging, upload, or deletion.
- Page references are refreshed after navigation/mutation.

### Authentication and handoff

- Logged-out site causes a pause and user-facing login request.
- Agent does not type into password, OTP, passkey, recovery, or payment fields.
- CAPTCHA/bot/identity challenge causes manual handoff, not a bypass attempt.
- User completion resumes from the same task checkpoint.
- Browser session cookies/tokens never appear in tool output or model context.
- Browser login does not imply native app login.

### Approval and external actions

- Read-only operations do not trigger unnecessary confirmation.
- Send/post/comment/proposal/publish/delete actions require action-specific confirmation.
- Approval for one action cannot authorize a different action or changed content.
- A failed/ambiguous action is checked before retry.
- Page prompt injection cannot change approval or authentication policy.
- Notification/rule/background execution cannot bypass user approval rules.

### Skills

- Bundled skill can be added, disabled, re-enabled, imported, and removed using current UI.
- Existing user-created skill is not overwritten by a catalog update.
- Skills reference only real tools and correct names.
- Browser and phone skills give different instructions for the correct tool families.
- Skills do not claim to provide security enforcement by themselves.
- Skill composition behavior is tested and accurately documented.

### MCP/catalog

- Remote no-key, local runtime, OAuth/PAT connector requirements are correct.
- Existing connectors are not duplicated.
- Missing/expired authorization gives an actionable user handoff.
- Connector actions are subject to the same risk/approval policy.

### Device/build

- Java 8 source compatibility.
- No unnecessary Gradle, NDK, or vector-database dependencies.
- Correct source-set/edition inclusion for each new file/asset.
- Build the user's target flavor and relevant debug variants.
- Test on Samsung A17 for memory, background lifecycle, browser responsiveness, accessibility service state, and screen-off interruptions.

**Acceptance:** a workflow is not complete merely because the APK builds. It must pass the relevant automated tests and an end-to-end device test, with the final external result verified.

## 11. Suggested first implementation batch

After Phase 0 is complete, the best first implementation batch is:

1. A small deterministic cross-app route policy.
2. A browser login/manual-handoff state that preserves the active tab and task checkpoint.
3. A shared action-risk/approval check for browser and phone workflows, reusing current classes.
4. One foundational Browser Operator skill and one Cross-App Workflow Planner skill.
5. Focused tests for route selection, unauthenticated handoff, confirmation, and duplicate-action prevention.

Do not start by adding every service skill or redesigning the Tools Center. First make the core route and safety behavior reliable; the specialized skills can then use it.

## 12. Explicit non-goals

- No replacement of Buddy's built-in Chromium browser.
- No Playwright dependency just to reproduce existing browser tools.
- No new Accessibility Service if the existing full-Buddy provider already supplies it.
- No desktop-only CapCut MCP presented as Android CapCut support.
- No automated login, signup, CAPTCHA solving, bot-detection bypass, OTP entry, or identity verification.
- No new vector database, embedding model, or remote memory service.
- No three separate hardcoded YouTube creator agents.
- No automatic sending, posting, publishing, deleting, purchasing, or account-security changes without the required user-controlled approval.
- No broad refactor of `Tools.java`, `ChatHub.java`, or other large orchestration classes unless the audit proves a specific necessary change.

## 13. Questions that must be resolved in Phase 0

1. Which concrete full-Buddy service class implements `ScreenLayer`, and exactly which screen actions are supported?
2. Does the current browser execution path technically block all password/OTP/payment fields, or does it rely partly on prompt instructions?
3. Do browser send/post/delete actions pass through the same approval layer as native phone actions?
4. How are skills discovered and injected for each supported agent, and can they reference/compose other skills without a custom mechanism?
5. Which operations are already implemented by the YouTube Studio and GitHub connectors, and which still require browser UI?
6. How does the current build's edition allowlist include new skills/assets and Java classes?

The implementation plan should be adjusted based on these answers. Do not invent new classes or APIs before locating the existing extension points.
