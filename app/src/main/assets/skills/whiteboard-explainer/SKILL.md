---
name: whiteboard-explainer
description: Create professional whiteboard explainer videos (VideoScribe/Doodly style) using Buddy's built-in browser for research, discuss the topic and script first, and render hardware-accelerated stroke-by-stroke MP4s with render_whiteboard. Does NOT access local storage assets unless the user explicitly asks.
---

# Whiteboard Explainer Video Studio

## 1. Discuss the Topic First (Before Rendering)
Unless the user has already provided a complete scene-by-scene script and format, **discuss the topic first**:
1. Clarify the **core message / angle** and target audience (educational, product pitch, tutorial, story).
2. Confirm **format**:
   - **YouTube Long-Form (16:9):** `width: 1920, height: 1080`
   - **YouTube Shorts / Reels (9:16):** `width: 1080, height: 1920`
3. Propose a concise **scene-by-scene outline** (hook, 2–4 explanation scenes, takeaway/CTA) and get the user's go-ahead before generating the final video.

## 2. Asset & Storage Policy (Strict)
- **Do NOT scan or use files from the user's internal storage, SD card, or external OTG storage unless the user explicitly asks you to.**
- By default, source all knowledge and references via Buddy's **built-in browser** (`browser_open`, `browser_read`, etc.) and generate **clean vector SVG paths** directly in the storyboard JSON.

## 3. Research & Visual Design Rules
- **Infinite Virtual Canvas:** Place each scene at a distinct `(camera.x, camera.y)` region on the virtual whiteboard so the camera smoothly pans and zooms between concepts instead of overlapping drawings.
  - Example for 1920×1080: Scene 1 at `(960, 540)`, Scene 2 at `(2880, 540)`, Scene 3 at `(2880, 1620)`, etc.
- **Outline First, Color Second:** Use bold dark marker strokes (`strokeColor: "#1A1A1A"`, `strokeWidth: 5`–`7`) and optional soft pastel `fillColor` (`"#FFE082"`, `"#90CAF9"`, `"#A5D6A7"`, `"#FFAB91"`) which automatically fades in after the stroke finishes.
- **Keep Text Crisp & Concise:** Short bullet phrases (3–6 words per line) with `fontSize: 44`–`64` so they read cleanly on phone screens.
- **Audio-First Pacing:** Write natural, conversational `narration` for every scene. `render_whiteboard` automatically synthesizes TTS and locks each scene's duration to the spoken audio.

## 4. Length and Colour (Required)
- When the user asks for a duration, set `"targetSeconds"` and write about **2.5 narration words per second** (60 s = about 150 words, in 6–8 scenes). Show new visuals in every scene.
- Icons get a soft colour disc behind them. Set `fillColor` to choose it, and use a matching darker `strokeColor` (e.g. `#1565C0` on `#90CAF9`).
- No decoration: add only what the narration says. Do not add highlights behind titles or words, or accent icons that only fill space.

## 4d. One Video, One Render (Required)
- One requested video is ONE `render_whiteboard` call, whatever its length. Never render parts or a series unless the user asks for separate videos.
- Over 2 minutes or 12 scenes: call `whiteboard_create` once (settings with `targetSeconds` for the whole video), send the scenes with `whiteboard_add_scenes`, 5–10 per call, check the returned `scenes` and `words`, then call `render_whiteboard` once with `project_id`.
- If a call fails or times out, do not start again: keep the same `project_id` and resend only the failed batch. Use `whiteboard_update_scene` to fix one scene.
- `already_queued` means it is done: do not send it again.

## 4c. Words First, Then Drawings (Required)
Do these in order, before `whiteboard_preview`:
1. Write the narration for every scene and count its words. Check the total against `targetSeconds`.
2. For each scene, pick the key words that need a picture or label. Draw only what is being said.
3. Then add one element (or small group) per key word, in spoken order.
4. Time each element to its word with `delayMs` (from the scene's start): `panMs` (500 if not set) + (words before the key word × 400 ÷ `speechRate`). Use `panMs` 500 for a scene without a camera.
5. Once one element has `delayMs`, give every element in that scene both `delayMs` and `drawMs`, because drawing is then no longer stretched to fit the voice. Each element should finish (`drawMs`, plus 700 if filled) before the next one starts.
6. If you change a scene's narration, recalculate its timing.

The timing is an estimate. `whiteboard_preview` shows finished scenes only, so it checks layout, not timing.

## 4e. Word Cues, Teaching Moves, Text Styles
- `"cue": "word"` on an element or layout item draws it when that word is said. The word must be in the scene's narration. Prefer this to `delayMs`, and cue elements in spoken order.
- When the cue word is said more than once, add `"occurrence": 2` (or 3, and so on) next to `cue`, on an element, layout item or link. Without it, the first one is used.
- In a scene with any `cue`, the app times every element itself and replaces `delayMs`, so the `delayMs` steps in 4c apply only to scenes without cues.
- Give an element or item an `"id"`, then add a move after it: `{"type":"ring","target":"id"}`, `{"type":"underline","target":"id"}`, `{"type":"arrow","from":"id1","target":"id2"}`. Moves accept `cue` too.
- Text `"style"`: `"title"`, `"body"` or `"label"`.
- People: icons `pose-standing`, `pose-pointing`, `pose-thinking`, `pose-walking`, `pose-celebrating`.
- `"layout": "slots"`: 2–3 `items`, each with its own `"slot"` (`left`, `center`, `right`), plus optional `"links": [{"from":"left","to":"center","cue":"word"}]` (slot names or item ids). Linked items need an icon. Slots sit side by side in 16:9 and stack in Shorts.

## 4a. Tools
- `whiteboard_find_icon` before using an unsure icon name.
- `whiteboard_preview` to check scenes before `render_whiteboard`; fix overlaps, then render.
- `render_whiteboard` queues the video and returns a `job_id`; videos render one at a time. Do NOT check `whiteboard_status` after queuing: queue everything, tell the user what is queued, and end your turn. When the user says to continue, call `whiteboard_status` once (no `job_id` lists all). If some are still queued or running, say so and stop. Each finished job's details, `savedTo`, `saveError` or `error` are in its `result`; apply the error rules below to that. `whiteboard_cancel` only when the user asks (`job_id`, or `all`).
- `render_whiteboard` asks the user where to save. If the result has `savedTo` or `saveError`, report it.
- `whiteboard_import` to bring in the user's hand, sounds, drawings or a ZIP pack (`kind: "pack"`, with `name`, `source`, `license` and `commercial_use` as the user states them; never assume `yes`). Show the contact sheet path, then use `approve`, `reject` or `nib` on single assets. Hands need the marker tip (`hand_right_black_180_420.png` sets it).
- `hand`: leave empty for the default `hand.png`, use an imported hand's name (find with `whiteboard_find_icon` query `hand`), or `"none"`.

## 4b. Free Voice, Music & SFX Options
- `theme`: `"classic"`, `"chalkboard"` or `"marker"`; a theme replaces `backgroundColor`.
- `hand`: Omit for the default, an imported hand's name, or `"none"` to hide it.
- Length: always pass `targetSeconds` when the user asks for a duration (3 min = 180, else 0), and write about 2.5 narration words per second (180 s is about 450 words; 10% either way is accepted). Plan the number of scenes from that before writing. Do not stop at a short summary.
- `sfxVolume`: 0 to 2 (0 is silent). `ambientMusic` defaults to `false`.
- `tool` (in the storyboard): `"hand"` (default), `"pencil"` or `"marker"` (the tool alone), or `"none"`.
- `lineStyle`: `"marker"` (default) or `"pencil"` (thinner graphite lines and a pencil sound). For a hand holding a pencil, use an imported pencil hand with `lineStyle: "pencil"`.
- Filled shapes and icons are colored in by the marker after the outline; `fillFadeMs` sets how long that takes (default 700).
- To render an earlier video again, call `render_whiteboard` with `project_id` (its `job_id`) and no storyboard, plus any volume to change.
- `voiceVolume` and `musicVolume`: 0 to 2, default 1. When the user asks for louder or quieter, render with that `project_id`, passing only the volume to change plus earlier volume choices (change by about 0.3).
- Element coordinates are board coordinates: if `camera.x` is one board to the right, add the board width to every element's `x`.
- A scene without `camera` starts on a clean board.
All audio is 100% free (no paid subscriptions):
- `voice`: Neural voice via `edge-tts` if installed in Buddy's Linux, automatically falling back to offline Android `TextToSpeech`.
  - **Amharic (`am-ET`):**
    - Female: `am-ET-MekdesNeural` (alias: `"amharic"`, `"mekdes"`, `"amharic_female"`)
    - Male: `am-ET-AmehaNeural` (alias: `"amharic_male"`, `"ameha"`)
  - **English Female Voices:**
    - US: `en-US-AriaNeural` (`"aria"`), `en-US-JennyNeural` (`"jenny"`), `en-US-AvaNeural` (`"ava"`), `en-US-EmmaNeural` (`"emma"`), `en-US-MichelleNeural` (`"michelle"`), `en-US-AnaNeural` (`"ana"`)
    - UK: `en-GB-SoniaNeural` (`"sonia"`), `en-GB-MaisieNeural` (`"maisie"`)
    - AU: `en-AU-NatashaNeural` (`"natasha"`)
    - IN: `en-IN-NeerjaNeural` (`"neerja"`)
    - CA: `en-CA-ClaraNeural` (`"clara"`)
    - IE: `en-IE-EmilyNeural` (`"emily"`)
    - ZA: `en-ZA-LeahNeural` (`"leah"`)
  - **English Male Voices:**
    - US: `en-US-AndrewNeural` (`"andrew"`), `en-US-GuyNeural` (`"guy"`), `en-US-ChristopherNeural` (`"christopher"`), `en-US-DavisNeural` (`"davis"`), `en-US-EricNeural` (`"eric"`), `en-US-BrianNeural` (`"brian"`), `en-US-SteffanNeural` (`"steffan"`), `en-US-RogerNeural` (`"roger"`)
    - UK: `en-GB-RyanNeural` (`"ryan"`), `en-GB-ThomasNeural` (`"thomas"`), `en-GB-OliverNeural` (`"oliver"`)
    - AU: `en-AU-WilliamNeural` (`"william"`)
    - IN: `en-IN-PrabhatNeural` (`"prabhat"`)
    - CA: `en-CA-LiamNeural` (`"liam"`)
    - IE: `en-IE-ConnorNeural` (`"connor"`)
    - ZA: `en-ZA-LukeNeural` (`"luke"`)
- `speechRate`: Optional float (`0.6` to `1.6`, default `1.0`).
- `markerSfx`: Boolean (default `true`) — plays recorded marker strokes while drawing, if the app has them.
- `ambientMusic`: Boolean (default `false`) — plays the bundled music loop, ducked under the voice, if the app has one.

## 5. High-Level Layout Templates (PREFERRED)
ALWAYS prefer high-level layout templates over raw manual `x`/`y` element positioning. The layout engine automatically calculates item spacing, font wrapping, icon backdrops, and format adaptation (16:9 vs 9:16 Shorts) with zero collisions:

1. **`title` / `one_big_idea`**: Header text at top, 1 hero icon + label in center.
2. **`steps`**: 2–4 sequential steps with icons and labels (horizontal layout with arrows in 16:9, vertical list in 9:16 Shorts).
3. **`compare`**: 2 contrasting items side by side in colored containers (`#E3F2FD` vs `#FFF3E0`).
4. **`checklist`**: 2–5 item vertical checklist with checkmarks.

### Example Layout Storyboard:
```json
{
  "width": 1920,
  "height": 1080,
  "theme": "classic",
  "subtitles": true,
  "scenes": [
    {
      "narration": "Here are 3 key habits for student productivity.",
      "header": "3 Key Productivity Habits",
      "layout": "steps",
      "items": [
        { "icon": "clock", "label": "Time Blocking" },
        { "icon": "brain", "label": "Deep Focus" },
        { "icon": "battery-charging", "label": "Nightly Recovery" }
      ]
    },
    {
      "narration": "Compare passive reading with active recall.",
      "header": "Passive vs Active Study",
      "layout": "compare",
      "items": [
        { "icon": "book-open", "label": "Passive Reading\n(Low retention)" },
        { "icon": "zap", "label": "Active Recall\n(High retention)" }
      ]
    }
  ]
}
```

## 6. Calling `render_whiteboard`
Pass a JSON string to `render_whiteboard`. You can use high-level `layout` scenes or raw `elements`.

## 6. Strict JSON Schema & Self-Healing Error Recovery Rules
1. **Board Clearing & Scene Persistence**:
   - Use `"clear": true` on a scene to force a clean board when switching topics.
   - Use `"continue": true` to keep earlier drawings on screen.
   - If neither is passed and the camera remains in the same canvas location, the board automatically clears to prevent overlapping element pile-ups.
   - When using the virtual infinite canvas, pan `(camera.x, camera.y)` to distinct regions (e.g., Scene 1 at `(960, 540)`, Scene 2 at `(2880, 540)`).
2. **Text Alignment & Subtitle Margin**:
   - `(x, y)` for text is the **top-left corner** of the text block.
   - Keep all elements above **80% height** (`y < height * 0.80`) when subtitles are enabled to prevent overlapping the subtitle overlay at the bottom.
3. **Strict Element Types**: Use `"rect"`, `"circle"`, `"line"`, `"text"`, `"highlight"`, `"path"`, or `"icon"`. Do NOT use `"rectangle"`, `"box"`, or `"ellipse"`.
   - **Real objects MUST use icons**: `{"type":"icon","name":"laptop","x":760,"y":320,"size":400}` (`x`,`y` = top-left). Names are Lucide/Tabler names such as `laptop`, `smartphone`, `user`, `house`, `car`, `banknote`, `lightbulb`. Boxes are only for diagrams and frames.
   - For an unknown icon the error lists similar names. Never replace a missing object with a box; tell the user which name is missing.
4. **Strict Property Names & Formats**:
   - Position & Size: Use `"x"`, `"y"`, `"w"`, `"h"`.
   - Circle Radius: Use `"r"`.
   - Text & Font: Use `"text"`, `"fontSize"`.
   - Hex Colors: Always use 6-digit hex strings like `"#1A1A1A"`, `"#FFD700"`, `"#90CAF9"`. Do NOT use plain color names like `"gold"` or `"yellow"`.
5. **Resolution Limits**: Max width `1920`, max height `1080` (or `1080x1920` for Shorts).
6. **Self-Healing Error Remediation Loop**: If `render_whiteboard` returns `status: "error"` or `success: false`, you MUST read the `error` message string, compare your generated storyboard JSON against the schema rules above, fix the malformed keys/values (e.g. adjust overlapping elements, fix subtitle margins, or correct hex colors), and automatically re-call `render_whiteboard` with the corrected JSON, at most 3 times. Then report the error to the user.
