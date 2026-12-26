---
name: video-production
description: Edit and produce videos locally using FFmpeg, FFprobe, and Remotion—cuts, silence removal, captions, loudness normalization, motion graphics, and platform exports.
---

# Video Production

Use this skill for video editing, audio cleanup, captioning, programmatic motion graphics, and export workflows.

## Always Inspect First
Run `ffprobe` before transforming any media:
- Resolution, aspect ratio, frame rate, codec, pixel format, duration, audio sample rate, and channels.

## Core Local FFmpeg Recipes
- **Lossless trim**: `ffmpeg -ss START -to END -i in.mp4 -c copy out.mp4`
- **Audio loudness normalization (YouTube/web target -14 LUFS)**:
  `ffmpeg -i in.mp4 -af loudnorm=I=-14:TP=-1.5:LRA=11 -c:v copy out.mp4`
- **Detect silence**:
  `ffmpeg -i in.mp4 -af silencedetect=noise=-35dB:d=0.6 -f null -`
- **Extract audio for transcription**:
  `ffmpeg -i in.mp4 -vn -ac 1 -ar 16000 audio.wav`
- **Burn SRT captions**:
  `ffmpeg -i in.mp4 -vf "subtitles=captions.srt" -c:a copy out.mp4`

## Platform Export Presets
- **YouTube (16:9)**: `1920x1080`, H.264 (`-c:v libx264 -crf 18 -preset medium -pix_fmt yuv420p`), AAC 192k, `-movflags +faststart`.
- **Shorts / Reels / TikTok (9:16)**: `1080x1920`, keep captions and key subjects inside the central safe zone.

## Remotion Motion Graphics
- Probe real timings and audio peaks first; drive cuts, punch-in zooms, and animated captions from measured timestamps.
- Always verify final duration, A/V sync, and audio peaks with `ffprobe` before delivering.
