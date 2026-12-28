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

## 4. Free Voice, Music & SFX Options
All audio is 100% free (no paid subscriptions):
- `voice`: Neural voice via `edge-tts` if installed in Buddy's Linux (e.g., `"en-US-AndrewNeural"`, `"en-US-AriaNeural"`, `"en-GB-SoniaNeural"`), automatically falling back to offline Android `TextToSpeech` (or set `"voice": "android"` to force offline TTS).
- `speechRate`: Optional float (`0.6` to `1.6`, default `1.0`).
- `markerSfx`: Boolean (default `true`) — adds subtle marker-on-paper sound during drawing strokes.
- `ambientMusic`: Boolean (default `true`) — adds a gentle voice-ducked ambient music bed.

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
  "ambientMusic": true,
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
Supported element types: `"path"` (SVG `d` attribute + `x`, `y`, `scale`), `"rect"` (`x, y, w, h, rx`), `"circle"` (`cx, cy, r`), `"line"` (`x1, y1, x2, y2`), `"highlight"` (`x, y, w, h, fillColor`), and `"text"` (`text, x, y, maxWidth, fontSize, align`).
