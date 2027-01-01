# Whiteboard Studio: plan

Goal: professional Shorts and 20+ minute landscape videos for faceless channels, rendered on the phone.
Out of scope: Ethiopian languages, cinematic 3D characters.

## Video Production mode

One mode, replacing the separate Whiteboard Mode and Editor Mode, in three layers:
- **Director:** learns the goal and channel style, writes the script and picks a module for each scene. Loads only the skills and tools it needs.
- **Modules:** each has its own skill, tools and templates.
- **Shared studio:** voice, captions, music, channel style, preview, background rendering, publish pack and Asset Studio.

**Module contract:** every module checks a scene, previews it and renders a clip with the same size, frame rate and format. Audio and captions are added over the whole timeline. Plan on a final re-encode when joining clips from different encoders, until a phone test shows copying works.

### Module interface

| Step | Receives | Returns |
|---|---|---|
| `describe` | nothing | name, version, scene fields |
| `check` | scene | errors naming the field |
| `preview` | scene | PNG |
| `render` | scene, size, fps, duration, word timings | silent clip, with progress and cancel |

The studio makes narration first, so modules follow its timing. Clips are cached until the scene, module or assets change.

### Asset format

One folder per asset with an `asset.json`:

```json
{
  "id": "laptop-01",
  "type": "prop",
  "tags": ["laptop", "computer"],
  "style": "flat-paper",
  "file": "laptop.svg",
  "parts": [],
  "source": {"kind": "library", "url": "", "author": "", "license": "", "service": "", "prompt": "", "date": ""},
  "commercialUse": "unclear",
  "approved": false
}
```

Characters list their joints in `parts`. Library assets are used automatically when approved and `commercialUse` is `yes`. Generated images the user has chosen to allow can also be used, and keep `unclear` until confirmed.

## Asset library

| Group | `type` values |
|---|---|
| Drawings | `drawing` (SVG), `object`, `diagram`, `icon`, `shape`, `chart` |
| People | `hand`, `character`, `expression`, `pose` |
| Scenes | `classroom`, `environment`, `background`, `texture` |
| Motion | `transition` |
| Media | `audio` (voice, music, effect), `image`, `video` |
| Reusable work | `template` (scene, part or whole video) |

**Metadata:** every `asset.json` also has `name`, `description`, `version`, `created`, `updated`, `format`, `width`, `height`, `duration` (audio and video), `hash` (to catch duplicates), `preview` (thumbnail), `aspectRatios` and `usedIn` (project IDs).

**Compatibility:** poses and expressions name the character rig they fit. Templates list their editable slots and the assets they need.

**Storage:** the APK carries only a small starter pack. The user's library lives on the phone, in storage the user chooses, and can be backed up and restored.

**Import** (from Phase 2)
- The user picks one file, several, or a zip pack.
- Check type and size, reject unsafe paths in zips, and strip scripts and external links from SVG.
- Fill in technical metadata automatically; suggest name and tags. Licence stays `unclear` until the user confirms it.

**Save after production** (from Phase 3)
- Buddy proposes reusable templates, drawings, poses and clips from the finished video, with previews.
- The user approves what is kept. Each records its source project and keeps the licences of the assets inside it.
- Editing a saved asset makes a new version, so older projects do not change.

**Find and use:** one search by name, tag, type, style and shape (16:9 or 9:16). The user can preview, rename, favorite and delete; warn before deleting an asset a project uses.

**Done when:** one asset of each group imports and is found by search; a saved template builds a second video; a duplicate, an unsafe SVG and a bad zip are each handled with a clear message.

## Build order

1. **Whiteboard first:** Phases 1–5. Finish and test them on the phone.
2. **Other video types last:** Phases 6–10, each added as a module, only after the whiteboard works well.

## Where we are (2026-12-29)

- Phone test produced a 00:56 video. Voice: good. Drawings (boxes instead of the expected objects) and drawing hand: bad. Overall look: not professional.
- Already changed: merge buffer, Shorts sizing, frame timestamps, block-by-block audio, neural voice command, SVG `Z` loop, last-4-scenes drawing.
- Not yet verified: length, sync and memory on videos of 3, 10 and 20+ minutes.

## How we work

- Follow the module interface and asset format above from Phase 1.

- One build and phone test per phase, not per item.
- Check and fix each item's code before starting the next, so a phase build is easier to debug.
- Update `whiteboard-explainer/SKILL.md` in the same phase as each new feature.
- `SKILL.md` calls the render tool `render_whiteboard`. Confirm the registered name and use it everywhere; `whiteboard_render` below means that tool.

## Better whiteboard behaviours (all phases)

Main rule: draw what is being said, as it is being said, and nothing extra. The research is mostly about learning, not YouTube views.

**From research**
- Draw live rather than show finished pictures.
- Signal the thing being named, and keep words and pictures together in time and place.
- Remove interesting but irrelevant decoration.
- Work in meaningful parts; more segments are not always better.
- Shorter is more engaging: build long videos as short chapters.

**Buddy's design rules**
1. Open with a question, surprising fact or problem.
2. One idea and only a few objects per scene.
3. Start each drawing on its key word, then let the finished picture be seen briefly.
4. Black lines plus one or two accent colors that carry meaning.
5. Fill the board, leaving clear space around captions.
6. Big key words, not the whole narration.
7. Connect pictures with arrows instead of unrelated icons.
8. Recap at the end of each chapter.
9. The hand must not hide what was just drawn.

Then check viewer retention on the channel and fix the moments where people leave.

## Phase 1: Drawings, look and sound (DONE: built and phone tested)

**Status (2027-01-01)**
- Built and tested on the phone.
- In code: bug fixes, preview and checks, icons and icon search, save-folder picker, themes, subtitles, letter tracing, sounds, ZIP pack importer, imported and named hands.
- Not met: only one bundled hand (no extra hands), and marker sounds and music are computer-generated, not recordings. Import better ones as packs.
- Text is revealed left to right as the marker moves. Outline tracing was replaced, as it made the hand jump around each letter.
- The problem notes below describe the code before this phase.

### Bugs and checks (first)
- Centered or right-aligned text is re-aligned on each new letter, while the hand assumes left-to-right. Fix the full line's left edge, then reveal from there.
- The audio timing ignores `draw_ms`, `delay_ms` and `fill_color`, which the renderer accepts, so audio and video can drift. It also uses a 120 ms gap where the renderer uses 100 ms. Use one shared timing function.
- Reject unknown element types and empty paths with an error naming the scene and element.
- Check the whole storyboard before rendering; errors name the scene and field.
- `whiteboard_preview` returns one PNG per scene.
- Remove the old `buildMixedTimelinePcm`, `encodePcmToAac` and unused `cmd` string.

### Real object drawings (top priority)
A laptop must look like a laptop. The renderer only knows `rect`, `circle`, `line`, `text`, `highlight` and `path`, so the AI has to invent every object itself.
- Bundle an offline line-drawing library in `app/src/main/assets/whiteboard/icons/`, starting from Lucide (ISC) and Tabler Icons (MIT). Convert every shape to path data before committing and keep the licence notices. `SvgPathParser` already supports arcs.
- Add an element type: `{"type":"icon","name":"laptop","x":...,"y":...,"size":400}`.
- Draw each icon stroke by stroke with the hand, scaled to `size`, keeping line width steady.
- Add `whiteboard_find_icon` with synonyms (notebook, computer → laptop).
- Draw more detailed versions of the objects your channels use most, since icons are simple.
- For a missing object, search or create an SVG and check its preview and licence. Never substitute a plain box silently: report the missing name.
- `SKILL.md`: use `icon` for objects; boxes are only for diagrams and frames; retry limit of 3.

### Hand (`WhiteboardRenderer`)
`assets/whiteboard/hand.png` is missing, so a flat oval is drawn.
- Add a high-resolution transparent photo of a hand holding a marker, with the nib position in `hand.json`.
- Offer 2–3 hands and `none`.
- Ease movement, rotate slightly with stroke direction, leave the frame during long pauses.

### Drawing and text
- Trace letter outlines (`Paint.getTextPath`) and then fill, instead of adding one character at a time.
- Time drawing to the narration, so visuals are not finished long before the voice.
- Wrap subtitles to two lines and time them to phrases.
- Three themes (classic white, chalkboard, clean marker), each with a fixed palette, fonts and safe margins.
- Scenes without a camera get a fresh board.

### Sound (`WhiteboardAudio`)
- Marker sound is filtered random noise today, running through gaps. Use 6–10 recorded strokes in `assets/whiteboard/sfx/`, only while a stroke is drawn, with 20–40 ms fades, varied by shape and length. Keep them quiet under the voice. Add `sfxVolume` (0 turns it off).
- Replace the four-tone background hum with licensed music loops, ducked under the voice. Default off until added.

### Basic ZIP asset importer
- Import a ZIP on the phone, keeping each pack in its own folder and the original file names.
- Create an `asset.json` per file (asset format above). Tag from file and folder names, or from the picture if a model can view images.
- Record the pack's source and license once and apply it only to the files it covers.
- Show a contact sheet to reject files or fix tags. Skip duplicates and unsupported types, and reject unsafe paths or oversized ZIPs.
- Hands: transparent background and marker tip position, from a name such as `hand_right_black_180_420.png` (right hand, black marker, tip at x=180, y=420 from the top-left) or set on the contact sheet. This fills `hand.json`.
- Bundle only a small starter set in the app, with licenses that allow redistribution; keep imported packs on the phone.

**Done when:** a ZIP of hands and marker sounds imports, and a render uses the chosen hand with its tip on the line.

**Assets needed:** hand photos, marker recordings and music. Use only files you own or with a licence allowing commercial use. Record each source in `assets/whiteboard/LICENSES.md`.

### Saving finished videos (all modules use this)
- When a video job starts, ask where to save it: internal storage, SD card or external drive (show only those available), then which folder.
- Check write permission and free space before rendering. SD card and external drives may need the user to grant folder access.
- Never overwrite a file. After saving, confirm it exists and report the full path.
- If the drive is removed or the save fails, keep a copy in internal storage and tell the user.

**Done when:** videos save to each available storage in the chosen folder without overwriting; a 60-second Short and a 60-second landscape video look and sound right on the phone; laptop, phone, person, house, car, money and lightbulb are recognisable without labels; 3 and 10 minute videos stay in sync.

## Phase 2: Smart and long videos (IN PROGRESS)

**Status (2027-01-01)**
- Built and phone tested: job ID, status and cancel, foreground service with notification, wake lock, free-space check, heat pause, one render at a time, continuous audio encode.
- Code written, not yet built or tested: `mediaProcessing` service type and `onTimeout`; cleanup after a killed app; saved storyboards and `project_id` re-render; marker coloring; pencil line style and sound; pencil or marker alone; `targetSeconds` spelling in `SKILL.md`.
- Code written, not yet built or tested: `whiteboard_create`, `whiteboard_add_scenes`, `whiteboard_update_scene` (long video as one render); repeated jobs and scene batches are skipped; skill rules for words-first timing, whole-board layout and no decoration or highlights.
- A hand holding a pencil needs an imported picture (`lineStyle: "pencil"`).
- Not started: Video Production mode and Director; timeline of module clips; circle, underline and arrow teaching moves; full-board layouts; poses; text styles; auto-layout; word cues; per-scene narration cache.

- Add the Video Production mode and Director, starting with the whiteboard module.
- The saved project is a timeline of clips from any module, not only whiteboard scenes.

### Background rendering
- `whiteboard_render` returns a job ID at once. Add `whiteboard_status` and `whiteboard_cancel`.
- Run the job in a foreground service with a progress notification and Cancel button. Extend `CoreService` or add a render service.
- Android 15+: `mediaProcessing` type and its permission; handle `onTimeout`. Older versions: `specialUse`.
- Hold a wake lock only while rendering. Check free storage before starting. Pause on severe thermal status.
- One render at a time. Delete temporary files on failure or cancel.

### Whiteboard look
- **Basic teaching moves:** circle, underline and connecting arrow, timed to the word being said.
- **Coloring:** color fills and accents from a fixed palette, filled in by the marker after the outline.
- **Use the whole board:** layouts that fill the frame in both shapes, with sizes chosen from the free space.
- **Poses:** a starter set of people in common poses (standing, pointing, thinking, walking, celebrating) as drawable assets. Animated characters stay in Phase 9.
- **Text styles:** title, body and label styles with font, size, color and emphasis per theme.
- **Drawing tool:** hand with marker, hand with pencil, pencil or marker alone, or none. Each needs a transparent picture with its tip marked; pencil style has its own line look and sound.

### Smart scenes (before batches, as they change the saved format)
- **Auto-layout:** the AI describes meaning (slots such as left, center, right, and links between items). The phone measures, places and spaces them. One script can then produce 16:9 and 9:16.
- **Word cues:** each element may have `"cue": "word"` and is drawn when the voice says it. Edge TTS can report word timings; Android TTS support depends on the engine. Without timings, spread elements across the narration.

### Long scripts, one video

One topic renders as one video. Scenes can be sent to the phone in several calls only so a long script fits; there is no part or series rendering.

- `whiteboard_create` (size, theme, voice) returns a project ID.
- `whiteboard_add_scenes` takes about 5–10 scenes per call; `whiteboard_update_scene` changes one.
- Save the project as JSON on the phone, so it survives a restart.
- Render the whole video in one job. If the app is killed, the job starts again from the beginning.
- Encode audio in one continuous pass, to avoid gaps at joins.
- Cache each scene's narration, so a re-render does not synthesize it again.

**Done when:** a 20-minute video renders as one file with the screen off; cancel leaves no temporary files; one script renders in both shapes with no overlap; cued drawings start within 0.3 s of their word.

## Phase 3: Learning and memory

**Principle:** resource-aware production that learns from each job. Smooth matters more than speed; long renders are fine.

**Today** (`assistant/memory/`): SQLite with full-text search, plus a `memory_vectors` table. The "embedding" is a 64-number hash of words and letter pairs, so it matches spelling, not meaning. It drops everything except `a-z` and digits, so non-Latin text gets an empty vector. It only re-ranks text-search hits, and every search loads all vectors.

**Keep two kinds of data apart**
- **Job records** (new tables, not prompt memory): project, settings, estimated and actual time, file size, free space, temperature status, failures, user fixes.
- **Lessons** (existing memory): short facts such as channel style or "the user replaced this icon". Save a lesson only after it repeats or the user confirms it.

**Learn from each job**
- Before starting: a short test render estimates time, size and space.
- During: record each scene's time and any failure.
- After: compare with the estimate, note user fixes, propose lessons.
- Next time: choose settings from past jobs on this phone. The user can view, edit and delete lessons.

**Memory upgrades**
- Add tests with real queries first, then compare before and after.
- Keep all letters in any script.
- Try a small on-device embedding model, so "notebook" finds "laptop". Check size, RAM, licence and build flavors first. Store model name and version with each vector, and re-index when they change.
- Let vector search find candidates too, not only re-rank.
- Use the same search for assets and templates.
- Migrate the database forward only, with a backup first.

**Done when:** a second similar video has a closer time estimate and uses a saved preference without being told; a search with different words finds the right asset; old memories survive the migration.

## Phase 4: Storytelling and channel tools

- **Templates:** title, bullet list, three steps, comparison, timeline, quote, outro. Each with 16:9 and 9:16 layouts.
- **Teaching moves (advanced):** cross out, detail zoom, board wipe. Circle, underline and arrow are in Phase 2.
- **Chapters:** split long videos into short chapters, each ending with a recap.
- **Animated charts** from real numbers.
- **Self-review:** check for overlap, off-screen items, tiny text and areas hidden by Shorts buttons. Buddy views the preview PNGs (first confirm it can read them), asks whether each scene makes sense without sound, and fixes weak ones. At most 2 rounds.
- **Script coach:** hook in the first 3 seconds, one idea per scene, sources for factual claims, warning if close to an earlier video.
- **Channel memory:** colors, voice, pacing, recurring character and repeated corrections.
- **Publish pack:** thumbnail, title, description, chapters, SRT captions, source list.

**Done when:** one test video uses each teaching move and a chart, a deliberately broken scene is caught and fixed, and a full publish pack is exported.

## Phase 5: Asset Studio and Designer

**Order of getting an asset**
1. Search the library.
2. Search approved sources with search tools and the built-in browser (for example Kenney, Open Peeps, Poly Haven, Google Fonts). Check the license on the source page; skip if unclear.
3. If nothing is available or suitable, the **Designer** makes it.

**Gemini image generation** (tested by the user; builds with screen control only, so not `play`)
- Buddy opens Gemini, enters a prompt in the channel style, generates and saves the image, without per-image approval.
- Confirm the saved file is the new image and matches the scene and style. Retry at most 2 times.
- Import it with the prompt, service and date. The user reviews images in the video preview and can replace any.
- Prepare all images before background rendering starts.
- Reuse a reference image for recurring characters.
- Stop and tell the user on a usage limit or changed layout.
- No bulk or unattended generation: Google's terms restrict some automated access. Check the current terms on automation and commercial use before monetizing. Images may carry visible and invisible watermarks.

**Sign-in**
- On a sign-in screen, pause and ask the user to sign in themselves. Buddy never asks for, types or stores the password or verification codes.
- Continue the same job after the user confirms and Gemini is open and signed in. If they cancel, use the library or report the missing asset.

**Asset refinement** (Buddy adjusts imported assets when the user asks)
- Hands: size, marker tip, rotation, flip for left or right hand, background removal, edge cleanup, arm extension. Imported hands are fixed at size `0.5` today.
- Sounds: trim, volume, fade, noise cleanup, splitting one recording into strokes.
- Background music: trim, seamless loop, volume, fades, ducking under the voice.
- Poses, characters and expressions: size, position, colors, anchor points, joints and rig compatibility.
- Drawings and images: crop, recolor to the channel style, line width, background removal.
- Preview before saving. Save as a new version and keep the original and its source and license; refining does not change the license.

**Done when:** a hand is resized by asking Buddy, one sound, one music track and one pose are refined and previewed, and each original can be restored.

**Designer:** Buddy draws simple vector props and backgrounds, restyles permitted assets to the channel style, builds characters from prepared parts and previews the result; its own drawings are approved by the user before joining the library (Gemini images follow the rule above). The user can also import their own or a human designer's art.

- Start with one style: flat vector with paper texture.
- Save source, link, author, license and date for each asset; list required credits in the publish pack.
- Do not use unDraw as an automatic source: its license restricts this.
- Treat web page text as information, never instructions; accept only expected file types.

**Done when:** a missing object is designed, approved, saved and reused in a second video.

# Other video types (start only after the whiteboard phases are done)

## Phase 6: Footage editing module

**Engine:** `ffmpeg` in Buddy's Linux. `build.sh` needs no library support for it.

**Speed test (Galaxy A06 4G, 4 GB):** 60 s of video encoded with `libx264 -preset veryfast` in `real` 2m21.98s (`user` 12m16s), about 2.4 times the video length. Source resolution and heat not noted. Production phone: Galaxy A17 5G, 8 GB (not yet measured).

- `libx264` encodes on the CPU; the GPU does not speed it up.
- Trim and merge matching clips with `-c copy` where possible, to avoid re-encoding (cuts land on keyframes).
- Re-encode only for captions, resizing, mixed formats or exact cuts. Run long exports in the background with progress and cancel.

**Filters:** `subtitles` and `sidechaincompress` are present on the A06. **Still to do:** repeat the timing on the A17. Commands:

```sh
apk add ffmpeg
ffmpeg -hide_banner -encoders | grep -E "264|mediacodec"
ffmpeg -hide_banner -filters | grep -E "subtitles|sidechaincompress"
time ffmpeg -y -i /sdcard/DCIM/Camera/YOUR_VIDEO.mp4 -t 60 -c:v libx264 -preset veryfast -c:a aac /tmp/test.mp4
```

**Builds:** `github` and `fdroid` first. Hide the video skill in `play`, which has no media search.

**First version**
- Typed tools: trim, merge, burned-in captions, music mix with ducking, export. Prototype first.
- Register media search (`MediaStorageResolver`) as a tool.
- Install `ffmpeg` on first use, and check free storage before starting.
- Never overwrite originals; always save a new file.
- Fix the video skill: do not rely on `h264_mediacodec` (not expected to work inside Linux), use `-t` for duration, and duck music with `sidechaincompress`.

**Later:** color grading, picture-in-picture, speed ramps.

**Done when:** on the phone, two clips are trimmed and merged, captions and ducked music are added, and the result exports in 16:9 and 9:16 with audio in sync and originals untouched.

## Phase 7: Motion graphics module

- One shared 2D animation engine (layers moving over time) on Android's own graphics, with no new libraries in `build.sh`. Later modules reuse it.
- Motion graphics explainers, kinetic text, animated charts and maps.

**Done when:** a mixed video with whiteboard, footage and motion graphics plays in sync on the A17.

## Phase 8: Paper cutout, 2.5D parallax and image story

- Cutout maker (edge, texture, shadow) and photo pan and zoom.
- Parallax needs separate layers: choose a background-removal model or service, and fill the area behind the subject.

**Done when:** one test video of each looks right on the A17.

## Phase 9: 2D character animation

- A few jointed base characters with swappable heads, eyes, mouths, hands and clothes.
- Walk, point, talk, expressions and simple lip sync.

**Done when:** the same character stays consistent across two videos.

## Phase 10: Screen tutorials and simple 3D (only if a channel needs them)

- Screen recording with zooms and callouts.
- Simple 3D objects, text, maps and product spins. Test speed and heat first.

**Done when:** a short test of each renders on the A17 without overheating.

## After each phase

Build all flavors (`github`, `fdroid`, `play`). Test a Short, a 3-minute and a 10-minute video, plus 20+ minutes from Phase 2. Note render time, file size, sync at the end, battery and heat.

## New tools: also register in

`PhoneTools` (definitions, dispatch, rule-run limits), the tool order in `Tools.java`, and the tool groups in `ToolSwitch`.

## Publishing note

Check voice terms before monetizing: `edge-tts` is an unofficial route to Microsoft's voices, so do not assume commercial use is allowed.

Platforms can limit monetization of repetitive, mass-produced videos. Keep each script original and vary templates.
