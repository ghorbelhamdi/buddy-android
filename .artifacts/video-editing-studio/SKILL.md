---
name: video-editing-studio
description: Professional AI-driven video editing studio for YouTube long-form videos and Shorts. Use when editing videos stored in internal storage, SD card, or external storage using Buddy's built-in shell and FFmpeg. Handles missing video names with topic discussion (zero to production), where resources are fetched via the built-in browser and online tools rather than local storage (unless requested). Includes interactive questionnaires (Shorts vs Long, 1080p vs 720p), voice-overs, sound effects, B-roll sourcing, generative image graphics (Nano Banana), color grading, and hardware-accelerated rendering.
---

# Video Editing Studio Skill

## 1. Initial Intake & Missing Video Name Handling
- **If a local video name/query is provided:** Proceed to media discovery in local storage (internal, SD card, OTG).
- **If the video name is missing or the user wants zero-to-production editing:**
  - Engage in topic discussion and script brainstorming.
  - **Online Resource Sourcing:** Instead of searching local phone storage, Buddy must use the app's **built-in browser (`buddy-browser`)**, web search, and network tools to search, download, and source required media resources (stock B-roll, background audio, reference images) from online sources, *unless the user explicitly asks to use their local storage*.

## 2. Interactive Questionnaire (Before Production)
Before generating shell commands or exporting, ask clarifying questions:
1. **Format:** Is this a **YouTube Short (9:16 vertical)** or a **Long-Form YouTube Video (16:9 horizontal)**?
2. **Export Quality:** Do you want **1080p HD** or **720p** export?
3. **Audio & Voice-Over:** Do you need background music, sound effects (SFX), or a recorded voice-over?
4. **Visual Elements:** Do you want text titles, subtitles, color grading / cinematic LUTs, or AI-generated intro graphics (Nano Banana)?
5. **Resources:** For zero-to-production mode, confirm what online B-roll / audio / browser-sourced assets should be fetched.

## 3. Storage Resolution & Media Discovery
- **Local Storage Search:** Used when editing existing local files (internal, SD card, OTG via `MediaStorageResolver`).
- **Browser & Online Sourcing:** Used during zero-to-production mode, leveraging `buddy-browser` and shell download utilities to acquire assets.

## 4. Hardware-Accelerated FFmpeg Shell Recipes
Generate precise commands for Buddy's built-in shell (`Shell.java`), leveraging Android hardware codecs (`-c:v h264_mediacodec` / `-c:v hevc_mediacodec`):
- **Trimming & Cutting:** `ffmpeg -ss start -i input -to duration -c:v h264_mediacodec -c:a aac output`
- **Speed Ramping:** `-filter_complex "[0:v]setpts=0.5*PTS[v];[0:a]atempo=2.0[a]"`
- **PiP / Overlay:** `-filter_complex "overlay=W-w-10:H-h-10"`
- **Audio Mixing & Ducking:** `-filter_complex "[0:a]volume=1.0[a1];[1:a]volume=0.2[a2];[a1][a2]amix=inputs=2[a]"`
