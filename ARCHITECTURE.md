# App architecture: how the parts connect, and the order they were built

Read this before improving the app. It is the map; HANDOFF.md has the detailed history and rules.
Names follow the shared glossary: **Feature** = what you see and use, **Engine** = shared machinery many
features use, **Operation** = one step an engine or feature does. Report problems as
"Feature > Operation: problem" (for example "Editor > Timeline drag: jumps 2 frames").

Package: `app/src/main/java/com/example/musicvisualizer/`. Three areas:

| Area | Folder | What it is |
|---|---|---|
| Live visualizer | top level | The original app: objects react to music live (file or captured audio) |
| Motion lab | `motion/` | The motion graphics engines plus ready-made demo scenes (Pastel dawn, Legendary) |
| Editor | `editor/` + `EditorScreen.kt`, `EditorPanels.kt` | The full editor: projects, layers, keyframes, lyrics, export |

## 1. The big picture

```
                    ┌────────────── Audio sources ──────────────┐
   song file ──► FilePlayer (Player engine)      CaptureHub ◄── other apps' audio
                    │  AudioFeed.readWindow()        │ (CaptureService)
                    ▼                                ▼
               AudioAnalyzer + Fft (Audio engine: Measure → Process → Beat detect)
                    │                    ▲
                    │                    │ updateFromFrame()  (same Process step, fed from a table)
                    │              SongAnalysis (Song analysis: Decode → Analyze → Cache, 60 levels/s)
                    │                    │
        ┌───────────┼────────────────────┼──────────────────────────────┐
        ▼           ▼                    ▼                              ▼
  Live visualizer   MotionAudio (copy of the levels for motion code)    BeatMap (beats, BPM, sections)
  VisualizerRenderer  ├── MotionAudio.Offline = exact levels at any time  │
                      ▼                                                    ▼
               Motion engines (motion/)  ◄──────── used by ────────  Editor (editor/)
               Time, Random, Wave, Physics,                           Project → ProjectRenderer
               Particle, Path spacing, Effects,                        → EffectsPass → Bitmap
               3D camera, Chaos, Text animators                        → preview on screen
                      │                                                → ProjectExport (MP4 / PNG)
                      ▼                                                         │
               Motion lab scenes (ClipScene)  → MotionExporter (H.264 encoder, audio track) ◄┘
```

`VisualizerViewModel` is the one place that owns the shared player, analyzer and analysis, and connects
them to whichever screen is open: the live visualizer, the Motion lab, or the Editor.

## 2. Live visualizer (top level)

| Part | File | Connects to |
|---|---|---|
| Player engine | `FilePlayer.kt` | Decodes the song (MediaCodec) → AudioTrack; implements `AudioFeed` so the analyzer reads exactly what is heard. `start(uri, startMs, play)` = Seek. |
| Capture | `CaptureHub.kt`, `CaptureService.kt` | Other apps' audio (AudioPlaybackCapture), also an `AudioFeed`. |
| Audio engine | `AudioAnalyzer.kt`, `Fft.kt` | `measure` (FFT → 96 bars, bass/mid/high, loudness), `process` (gain, contrast, smoothing, beat). `updateFromFrame` runs the same Process step from Song analysis. |
| Song analysis | `SongAnalysis.kt` | Whole song measured once, cached. Used by the live view, Motion lab, Editor previews and exports. |
| Settings engine | `Settings.kt`, `SettingsStore.kt` | `Registry` lists every setting once; the panel is built from it; auto-save. |
| Scene | `Scene.kt` | Objects (Star, Bars, App UI) + background. |
| Renderer | `VisualizerRenderer.kt` | Update (per-object animation) and Draw; Hit test for Edit mode; Image warp. |
| App UI builder | `AppUi.kt`, `ScreenshotSplitter.kt` | Turns a screenshot of any app into reacting elements. |
| Image store | `ImageStore.kt` | Picked pictures copied into the app, cleaned when unused. |
| Panel | `SettingsPanel.kt`, `VisualizerScreen.kt` | The floating settings panel; buttons "✦ Editor" and "✦ Motion lab" open the other screens. |

## 3. Motion engines (`motion/`): the shared building blocks

Every engine is a plain function of time (same time → same picture), so preview, scrubbing and export match.

| Engine | File | Main operations | Used by |
|---|---|---|---|
| Time / Keyframe engine | `TimeEngine.kt` | `Ease`, `progress`, `presence` (fade in/out of a time span), `lerp`, `lerpColor`, `Track`/`Key`, `MorphState`, `stagger` | Clips, editor text presets, keyframes |
| Random engine | `RandomEngine.kt` | `Rnd.f/range` (seeded), `noise`, `noise2`, `wiggle` | Particles, scribbles, glitch, glyphs, cuts "random" |
| Wave engine | `WaveEngine.kt` | `Ripples` (launch on beats), `travellingWave` | Line wave, ripples |
| Physics engine | `PhysicsEngine.kt` | `Spring`, `Bodies` (gravity, bounce, music as a force) | Bouncing balls generator |
| Particle engine | `ParticleEngine.kt` | `Emitter` (pure function of time), `Bursts`, `ParticleDraw` | Sparkles, embers, rain, splatter |
| Path spacing | `PathSpacing.kt` | `place` (even spacing facing the path), `drawPart` (draw-on) | Shape reveal, scribbles, emblem |
| Effects engine | `EffectsEngine.kt` | `Glow`, `LightRays` (god rays blocked by layers), `Grade`, `FilmFinish` | Clips and editor layers / adjustment layers |
| 3D camera | `Camera3D.kt` | `project`, `layer`, `drawMesh` | Wireframe, grid floor |
| Chaos | `Chaos.kt` | `Attractor` (Clifford) | Attractor generator |
| Text animators | `TextAnimator.kt` | `WordLine`, `Typewriter` | Lab text clips (editor text uses `editor/TextLayer.kt`) |
| Motion audio | `MotionAudio.kt` | `copyFrom(analyzer)` live, `Offline` (exact levels from Song analysis), `synthetic` | Everything that reacts to music |
| Stage + clips | `MotionScene.kt`, `Clips.kt`, `Scenes.kt` | `Stage` (fixed 1920×1080, letterboxed), `Clip`, `ClipScene` (hide/solo) | Motion lab; the editor wraps clips as Generator layers |
| Export engine | `MotionExporter.kt`, `AudioTrackEncoder.kt` | `encodeMp4` (H.264 via YUV input, MediaMuxer) with optional AAC song track; `renderFrames` | Motion lab export and editor export |
| Crash log | `CrashLog.kt` | `install`, `write`, `read` | Shown in the lab; written by failed exports |

## 4. Editor (`editor/`, `EditorScreen.kt`, `EditorPanels.kt`)

### Data
- `Project.kt`: `Project` (name, fps 24/30/60, size, length in frames, song + song start, background, layers,
  lyrics text + timed `lyricWords`, markers). Saved as JSON.
- `Layer`: type (Shape, Text, Lyrics, Image, Video, Frame sequence, Drawing, Generator, Cut list, Adjustment, Group),
  start/end frame, visible, locked, `parent` (parenting/groups), animatable props, text settings `str`,
  colours, **music reaction (amount 0 = static, the default)** with source and target, effects list, `blocksLight`.
- `AnimProp` + `Keyframe` + `KeyEase`: every number can be keyframed on whole frames; `at(frame)` interpolates
  (fractional frames allowed underneath), `set` auto-keys when the property already has keys.

### Drawing a frame (same path for preview and export)
```
EditorState.renderPreview()  /  ProjectExport.run()
   └─ ProjectRenderer.renderFrame(bitmap, project, frame, audio, scale, solo)
        for each layer in order (skips groups, cut lists, mattes, layers hidden by a cut list):
          layerMatrix()  = own position/scale/rotation × parents × music reaction
          EffectsPass.beginLayer()   (own buffer when the layer has effects or a matte)
          LayerDraw.draw()           Shape / Text+Lyrics (TextLayer) / Image / Video (VideoFrames) /
                                     Sequence / Drawing / Generator (Generator.kt → motion clips & generators)
          EffectsPass.endLayer()     blur, invert, RGB split, tint, track matte (in / out),
                                     depth of field (layer "depth" vs project "focus" × "dof")
        Adjustment layers: EffectsPass.adjust() = grade, film finish, flash, invert, RGB split on everything below
        Light rays: LightRays + every layer with "blocks light" drawn as a silhouette
```
- Text on a path: `TextPath` (TextLayer.kt) builds an arc / circle / wave and places letters with Path spacing.
- `Project.props`: project-wide animatable values (depth of field "focus" and "dof"), keyframed like layer props;
  the panel row for any animatable value is `AnimRow` (`PropRow` = AnimRow for a layer prop).
- `Cuts.kt`: a Cut list layer switches between its child layers (shots) on beats, every N frames or on markers.
- `BeatMap.kt`: beats, BPM and sections from Song analysis, turned into project frames (used by snapping, cuts, ruler).
- `Lyrics.kt`: `.lrc` import (line and word timing) and `LyricSync` (tap along while the song plays).
- `Templates.kt`: built-in starting projects (Empty, Collage = your go-to style, Poster red/white/blue, Minimal lyrics),
  `palette(bitmap)` (colours from album art) and `recolor`.
- `ProjectStore.kt`: projects, templates, fonts and imported media in app storage.
- `ProjectExport.kt`: MP4 (H.264, optional song audio, motion blur by sub-frame averaging) or PNG sequence
  (optionally transparent). Uses the Motion export engine; runs on a private copy so editing can continue.

### State and screen
- `EditorState.kt`: the open project, playhead (frames), selection, solo, snapping, undo/redo (every change goes
  through `edit {}`), auto-save every 2 s, preview rendering, beats.
- `VisualizerViewModel` (editor section): connects the editor to the shared song player and analysis:
  `openEditor/closeEditor`, `editorTick` (loads the project's song, keeps picture locked to the song),
  `editorSeek`, `editorTogglePlay`, `editorSetSong`, `editorExport`, `lyricSync`.
- `EditorScreen.kt`: the docked "studio" layout (user's reference, 2026-12-09):
  menu bar (File, Edit, Composition, Layer, Effect, Animation, View, Window, Help) + tool bar (select, hand, zoom,
  text, shape, pen, Snapping, undo/redo, Export); **left** Project bin (compositions = saved projects, Media, Fonts,
  song; tap media to add it) / Effect Controls; **centre** Composition viewer (tool-dependent gestures, zoom/pan,
  quality, safe areas, render time); **right** Preview transport, Properties (`LayerPanel`), and collapsible Align,
  Audio (`SongSection`), Effects & Presets (`AddPanel`), Lyrics; **bottom** Timeline (timecode, search, ruler in
  seconds:frames with beats/sections/markers, layer rows with eye/solo/lock/label/#/twirl/fx/♪/Parent, twirl-down
  property rows with stopwatch, ◂◆▸ key navigation, drag-to-change values and draggable keyframes) and Render Queue
  tab (`ExportPanel`). Dialogs: New/open project (`ProjectsPanel`), Composition settings (`ProjectPanel`).
- `EditorUi.kt`: the editor's look and shared widgets: colours (ED_*), `EdButton`, `PanelBar`/`PanelTab`,
  `SectionBar`, `MenuTitle`/`MenuEntry`, `DropChoice`, `ScrubValue` (drag a blue number, tap to type),
  `EditorDialog`, `Glyph`/`GlyphButton` (drawn icons).
- `EditorPanels.kt`: panel contents reused by the layout: `LayerPanel`, `AnimRow`/`PropRow`, `EffectsEditor`,
  `AlignSection`, `SongSection`, `AddPanel`, `LyricsPanel`, `ExportPanel`, `ProjectsPanel`, `ProjectPanel`.
  `LayerPresets` = every "new layer" command (menus, tools, panel); `addImageLayer`/`addVideoLayer`/`addEffect`.

## 5. Build order (what was built when)

1. **M1** File playback + FFT bars (Player, Audio engine).
2. **M2** Capture other apps' audio (CaptureHub, CaptureService).
3. **M3** Star / Sun / Bars with custom images and settings.
4. **M4** Scene of objects, data-driven Settings engine (`Registry`), floating panel, auto-save.
5. **M5** Bars Box mode (corner warp = Image warp) and Free mode; Edit mode (drag on screen, Hit test).
6. **M6** App UI mode (any app's screenshot → reacting elements), contrast curve.
7. **M7** Song analysis (whole song pre-measured, cached), seek, loop, timing.
8. **App UI builder** auto-split screenshot, drag-to-crop, icon grid; compact tabbed panel. (Merged to main 2026-12-06.)
9. *(branch ui-cleanup-trace, separate thread)* panel cleanup, groups, Curve bars, Trace tool with AI snap.
10. **Motion lab** (branch motion-lab): every motion engine + 20 s "Pastel dawn" demo, Debug overlay, MP4 export.
11. Fixed 16:9 Stage, clip timeline (hide/solo/seek), 60 s "Legendary" scene timed to your song.
12. Red/white/deep-blue Legendary; clips take colours as settings; grid floor, blinds, stripe wipes, emitter.
13. Export crash fix: software canvas + YUV encoder input; crash log.
14. **Editor** (this step): project model with frame keyframes → renderer + effects pass → text/lyrics, media,
    drawings, generators, cut lists → beat map, lyric sync → templates, palette → MP4 with song audio and PNG export
    → editor screen, timeline and panels → wired into the view model → depth of field and text on a path.
15. **Studio layout** for the editor (menu bar, tools, Project / viewer / Properties / Timeline panels).

## 6. Where to add things (reuse first)

- **New layer kind**: add to `LayerType`, draw it in `LayerDraw.draw` (and `bounds`), add a button in `AddPanel`.
- **New generator** (anything procedural): add a kind to `Generator.kinds` and a branch in `Generator`; reuse the
  motion engines (Rnd, Emitter, PathSpacing, Glow…) rather than writing new maths.
- **New effect**: add a kind to `EffectsPass` (per-layer in `endLayer`, whole-picture in `adjust`) and a chip in `EffectsEditor`.
- **New text animation**: add a preset to `TextPresets` (TextLayer.kt); it works for Text and Lyrics layers.
- **New animatable setting**: read it with `l.p("key", default).at(frame)`; the Layer panel's `PropRow` gives slider,
  ±, keyframe and easing for free.
- **New template**: add to `Templates.builtIn`.
- **Music reaction**: only through the layer's music amount/source/target (opt-in, 0 = static).
- Keep preview and export on the same drawing path (`ProjectRenderer.renderFrame`).
