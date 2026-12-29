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
- Decorate each scene: a `highlight` behind the title, and 1–3 small accent icons (`sparkles`, `star`, `check`, `arrow-right`) around the main object.

## 4a. Tools
- `whiteboard_find_icon` before using an unsure icon name.
- `whiteboard_preview` to check scenes before `render_whiteboard`; fix overlaps, then render.
- `render_whiteboard` asks the user where to save. If the result has `savedTo` or `saveError`, report it.
- `whiteboard_import` only when updating marker sound or music. Your custom `hand.png` is used by default when `"showHand": true` (leave `"hand"` omitted or empty).

## 4b. Free Voice, Music & SFX Options
- `theme`: `"classic"`, `"chalkboard"` or `"marker"`; a theme replaces `backgroundColor`.
- `hand`: Omit or leave empty to use your custom `hand.png`, or set to `"none"` to hide it. `sfxVolume`: 0 to 2 (0 is silent). `ambientMusic` defaults to `false`.
- A scene without `camera` starts on a clean board.
All audio is 100% free (no paid subscriptions):
- `voice`: Neural voice via `edge-tts` if installed in Buddy's Linux (e.g., `"en-US-AndrewNeural"`, `"en-US-AriaNeural"`, `"en-GB-SoniaNeural"`), automatically falling back to offline Android `TextToSpeech` (or set `"voice": "android"` to force offline TTS).
- `speechRate`: Optional float (`0.6` to `1.6`, default `1.0`).
- `markerSfx`: Boolean (default `true`) — plays recorded marker strokes while drawing, if the app has them.
- `ambientMusic`: Boolean (default `false`) — plays the bundled music loop, ducked under the voice, if the app has one.

## 5. Calling `render_whiteboard`
Pass a JSON string to `render_whiteboard`:
```json
{
  "width": 1920,
  "height": 1080,
  "fps": 30,
  "backgroundColor": "#FAF9F6",
  "paperGrain": true,
  "showHand": true,
  "subtitles": true,
  "voice": "en-US-AndrewNeural",
  "markerSfx": true,
  "ambientMusic": false,
  "scenes": [
    {
      "narration": "Ever wondered how HTTPS keeps your data safe on public Wi-Fi?",
      "camera": { "x": 960, "y": 540, "zoom": 1.0, "panMs": 500 },
      "elements": [
        {
          "type": "highlight",
          "x": 680,
          "y": 130,
          "w": 560,
          "h": 68,
          "fillColor": "#FFF59D",
          "drawMs": 500
        },
        {
          "type": "text",
          "text": "How HTTPS Works",
          "x": 960,
          "y": 180,
          "maxWidth": 1400,
          "fontSize": 64,
          "align": "center",
          "strokeColor": "#1A1A1A",
          "drawMs": 1100
        },
        {
          "type": "rect",
          "x": 660,
          "y": 320,
          "w": 600,
          "h": 320,
          "rx": 24,
          "strokeColor": "#1A1A1A",
          "fillColor": "#E3F2FD",
          "strokeWidth": 6,
          "drawMs": 1200,
          "fillFadeMs": 350
        },
        {
          "type": "path",
          "d": "M 0 40 L 40 0 L 80 40 L 80 100 L 0 100 Z",
          "x": 920,
          "y": 420,
          "scale": 1.2,
          "strokeColor": "#1565C0",
          "fillColor": "#90CAF9",
          "strokeWidth": 5,
          "drawMs": 1000
        }
      ]
    }
  ]
}
```

## 6. Strict JSON Schema & Self-Healing Error Recovery Rules
1. **Strict Element Types**: Use `"rect"`, `"circle"`, `"line"`, `"text"`, `"highlight"`, `"path"`, or `"icon"`. Do NOT use `"rectangle"`, `"box"`, or `"ellipse"`.
   - **Real objects MUST use icons**: `{"type":"icon","name":"laptop","x":760,"y":320,"size":400}` (`x`,`y` = top-left). Names are Lucide/Tabler names such as `laptop`, `smartphone`, `user`, `house`, `car`, `banknote`, `lightbulb`. Boxes are only for diagrams and frames.
   - For an unknown icon the error lists similar names. Never replace a missing object with a box; tell the user which name is missing.
2. **Strict Property Names & Formats**:
   - Position & Size: Use `"x"`, `"y"`, `"w"`, `"h"`.
   - Circle Radius: Use `"r"`.
   - Text & Font: Use `"text"`, `"fontSize"`.
   - Hex Colors: Always use 6-digit hex strings like `"#1A1A1A"`, `"#FFD700"`, `"#90CAF9"`. Do NOT use plain color names like `"gold"` or `"yellow"`.
3. **Resolution Limits**: Max width `1920`, max height `1080` (or `1080x1920` for Shorts).
4. **Self-Healing Error Remediation Loop**: If `render_whiteboard` returns `status: "error"` or `success: false`, you MUST read the `error` message string, compare your generated storyboard JSON against the schema rules above, fix the malformed keys/values, and automatically re-call `render_whiteboard` with the corrected JSON, at most 3 times. Then report the error to the user.
