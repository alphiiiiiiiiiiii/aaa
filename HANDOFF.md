# Handoff: Android Music Visualizer (for continuing in a new chat)

Read this fully before doing anything. Milestones 5, 6 and 7 were built in a later chat (see section 4). The user keeps adding and changing features: read section 9 before changing code.

## 1. What this project is
A customizable Android music visualizer app that the user (a YouTube creator) uses as the visual part of
music playlist videos. The user **screen-records** the app (export to MP4 is NOT a priority).
Visual quality, customization and feel matter most. Everything must be real, working code (no fake data).

## 2. Working rules (from the user's original brief)
- Do not rush; correctness first. Never claim something works unless it was tested. Say so when something is untested.
- Do not silently drop requirements. Explain limitations honestly.
- Keep it simple and maintainable; build incrementally; keep a list of done/unfinished work.
- Ask only questions that really matter. The user reads on a phone/tablet: keep answers short, lead with the answer.
- The user wants custom images (PNG with transparency, JPG, WebP) usable for EVERY visual object.
- Settings must be **saved automatically** (the user insisted).

## 3. Environment facts
- Claude's sandbox has NO Android SDK, Kotlin compiler or internet: the code **cannot be compiled or run by Claude**.
  Only the pure math was tested (Python port). Say "untested" for everything else.
- The user builds with **GitHub Actions** (`.github/workflows/build.yml`, Gradle 8.9, AGP 8.5.2, Kotlin 1.9.24,
  Compose compiler 1.5.14, Compose BOM 2024.06.00, minSdk 29, targetSdk 34, no Gradle wrapper needed).
- The user uploads the project to a GitHub repository by dragging files from an extracted zip on an 8-year-old
  Windows laptop (the tablet browser flattens folders; that broke the first build). The APK is downloaded from the
  Actions run (artifact "MusicVisualizer-debug-apk") and installed on a **Galaxy Tab running Android 13+**.
- When a build fails, ask for the lines starting with `e: file:///` (search the log for `e: file`).
- Deliver each milestone as a zip in /mnt/user-data/outputs and call present_files.
- Past compile mistakes to avoid: a Kotlin property `foo` with a function `setFoo(x)` causes a JVM signature clash;
  `withFrameNanos` needs `import androidx.compose.runtime.withFrameNanos`.

## 4. Done so far (all tested by the user on the tablet unless noted)
1. File playback + FFT bars: in sync, feels good.
2. Capturing other apps' audio (MediaProjection + AudioPlaybackCapture, foreground service): works; Spotify can't be captured (it blocks capture).
3. Star / Sun / Light / Bars with custom images and settings: tested by the user.
4. (Milestone 4, **written, not yet tested by the user**): scene of objects (Star, Sun = Star with rays, Bars),
   Light removed, merged Star+Sun (rays optional, core spin), colored section cards, floating overlay panel with
   opacity slider, typed number boxes, auto-save of the whole scene. Old saved settings do not carry over.
   Tested by the user: works well.
5. (Milestone 5, **written, not yet tested by the user**): Bars object has `bars.layout` = Fit in box (0) / Free bars (1).
   Box = 4 corners `box.tlx..box.bly` in % of screen (-50..150), bars laid out in a flat local rect and mapped bilinearly;
   images warped with `Matrix.setPolyToPoly` + `drawIntoCanvas`. Free bars: positions `fb.x#i`/`fb.y#i` (absent = automatic
   row from `BarLayout.autoX/autoY`). Per-bar overrides stored as "key#index" (`fb.w`, `fb.len`, `fb.rot`, `fb.follow`,
   `fb.freq`, `fb.ownColor`, `fb.color`, `fb.image`), looked up via `Registry.paramFor` (strips "#i"). Section gating now
   uses `gateKey` + `gateValue`. Edit mode (VM `editMode`): renderer `hitTest` -> `Hit` (StarCenter, BoxCorner, BoxBody,
   FreeBar); VM `dragStart/dragBy/dragEnd/tapAt`; handles drawn by `drawEditHandles`; floating "Editing" bar with Done.
   Type-checked in Claude's sandbox against Compose Desktop 1.6.11 + Robolectric android-all 14 jars (Kotlin 1.9.24):
   no errors except ones caused by Android-only libraries that were not available. Tested by the user: works well.
6. (Milestone 6, **written, not yet tested by the user**). USER GOAL: build visualizers from ANY app's UI, not only
   Samsung Notes, so everything is generic. `Mode.UI` ("App UI"): frame `ui.x/ui.y/ui.width/ui.aspect/ui.rotation`,
   reference screenshot `ui.ref` (+ `refShow`, `refOpacity`, "match frame to screenshot" button), optional frame fill,
   shared audio response `ui.*`. Elements are indexed settings `el.*#i`, count in hidden `ui.count` (max 160): kinds
   Icon / Circle / Rounded box / Line / Text / Piece of screenshot (crop `el.cropL..B`, cover color, stays in place).
   Reactions per element: follow (still/loudness/bass/mid/high/chosen freq), grow, jump up, tilt, fade, beat pulse,
   glow, loud color. `IconLib` (AppUi.kt) = 35 vector icons on a 24 grid. `UiTemplates.samsungNotes()` = toolbar
   measured from the user's 1848x158 screenshot. Settings now also has `texts` (Param.TextInput). Element add/
   duplicate/delete/reorder use `Settings.remapIndices` / `copyIndex`. Edit mode: `Hit.UiElement`, `Hit.UiFrame`.
   Audio levels got `bg.contrast` (power curve on bass/mid/high/loudness; beat detection uses the plain bass).
   Tested by the user: looks good.
7. (Milestone 7, **written, not yet tested by the user**): `SongAnalysis` decodes the whole opened file on a background
   thread and stores un-gained levels (96 bars + bass, mid, high, loudness) as bytes at 60 fps, cached in
   cacheDir/analysis (20 newest songs). `AudioAnalyzer` is split into `measure` (FFT -> levels) and `process`
   (gain, contrast, smoothing, beat); `updateFromFrame` feeds it table values; `fixedPeaks` = "Whole song" scaling
   (98th-percentile peaks). VM `tick` reads the table at `player.positionSec + bg.timing`. `FilePlayer.start(uri,
   startMs, play)` seeks by restarting decode at a sync point (`baseUs` = first decoded timestamp). Seek bar, ±10 s,
   `bg.loop`, analysis status in the Audio source card. Built with video export in mind (fixed 60 fps table).
8. (App UI builder, branch `app-ui-builder`, on top of milestone 7, **not yet tested by the user**):
   `ScreenshotSplitter` (pure Kotlin, tested on the JVM with the user's Samsung screenshot: 26 correct pieces)
   finds parts by per-row background color + ink threshold (`ui.splitDetail`) + grow/join radius (`ui.splitJoin`),
   VM `autoSplitScreenshot` replaces old pieces, frequencies bass-left to treble-right. The App UI panel is custom
   and compact (`AppUiPanel` in SettingsPanel.kt): setup card with tabs Screenshot/Frame/Fill/Response, elements card
   with add row, thumbnail strip (`ElementThumb`), actions, tabs Look/Place/React (`elementTab`), `IconGrid`,
   one-line `CompactNum`/`CompactChoice`. Edit mode: dragging a piece moves its cut-out, `Hit.PieceCorner` resizes it.
   New App UI starts with no elements.
   General panel (user asked to try improving it): 4 cards only. "Music" (small buttons, seek), "Objects" (compact
   layer list, front-most on top, tap "shown/hidden" to toggle; add + action rows), the selected object as ONE tabbed
   card (`ObjectTabsCard`; tab -> section titles in `STAR_TABS` / `BAR_TABS`; unlisted sections fall into "More", so
   new sections still appear), and "Background, levels & panel" (tabs). All controls use `compact = true`. The user
   may still direct further changes (what to merge or delete, colors and feel).

9. (Panel cleanup + Trace tool + Curve, branch `ui-cleanup-trace`, **not yet tested by the user**):
   Buttons and tabs half size (`SmallButton`, `TabChips`, choices use `SmallButton(selected=)` instead of FilterChip).
   Add row is only + Sun, + Box bars, + Trace from picture (+ Star / Free bars / App UI / Samsung Notes removed by the user;
   App UI objects in saved scenes still work). Position sliders are hidden (`Registry.handPlaced`, skipped in
   `ParamControl`): positions are set by dragging. All "tint image" toggles deleted. Card open/closed and tab choice
   survive hiding the panel (`PanelMemory` in SettingsPanel.kt). Rename objects and groups (Rename button).
   Groups: `SceneGroup` + `SceneObject.groupId` (members always contiguous in the list), `Scene.selectedGroupId`,
   `Scene.isShown` (object and group visibility); VM makeGroup/ungroup/duplicateGroup/deleteGroup/moveUnit; dragging any
   member of the selected group in Edit mode moves all of them via `Placement.offset` (Settings.kt, also used for
   StarCenter/BoxBody/UiFrame drags). Bars > Curve style: `bars.style` (Boxes/Curve) + section "Curve" (`curve.mode`,
   `curve.thick`, `curve.smooth`), drawn by `drawCurveBars` (Catmull-Rom through the bar levels, mapped into the box).
   Trace tool: `OutlineSnapper` (pure Kotlin GrabCut: trimap from the trace, GMM colour models, Dinic graph cut;
   JVM test ~98% overlap on synthetic shapes), `TraceSession` (pixels, mask, brush labels, undo, overlay),
   `TraceEditor` (TraceScreen.kt: Trace / Add / Remove tools, two-finger zoom, Pen only). "Add as object" saves the
   cut-out PNG (`ImageStore.save`) and adds a Star with it as `star.image` (`Registry.cutoutPreset`).

10. (Round 2 on branch `ui-cleanup-trace`, **not yet tested by the user**): Trace tool > **AI snap** (default on):
   `AiSegmenter` sends the area around the trace (squared, >= 512 px) to ML Kit subject segmentation
   (`play-services-mlkit-subject-segmentation:16.0.0-beta1`, model fetched by Play services; manifest meta-data),
   `OutlineSnapper.fromConfidence` keeps things mostly inside the trace. Colour snap (AI off or AI failed) now floods
   the background from a ring outside the trace (`snapOnPlain`, per-colour tolerance, Tolerance slider) and only
   falls back to the graph cut on busy backgrounds. Tested on the user's pens-on-white screenshot: colour snap gets
   saturated pens cleanly but loses white/pale parts (why AI snap was added). `ThinSlider` replaces every Material
   Slider. Curve picture: `bars.image` fills/strokes the curve via a BitmapShader mapped to the box corners.
   Object/group actions moved into a long-press / right-click menu on the layer row (`layerClicks`, DropdownMenu).

## 5. Architecture (package com.example.musicvisualizer)
- `AudioFeed` interface: `sampleRate`, `readWindow(dest)`. Implemented by `FilePlayer` (MediaCodec decode -> AudioTrack,
  mono ring buffer read at the playback head, so visuals match what is heard) and `CaptureHub` (AudioRecord via
  AudioPlaybackCapture, started by `CaptureService`, a mediaProjection foreground service).
- `AudioAnalyzer` + `Fft`: 4096-pt FFT, Hann window, 96 log-spaced bars (35 Hz–16 kHz) with treble tilt compensation,
  auto-gain, bass/mid/high energy, RMS loudness (separate from frequency), beat envelope. Exposes smoothed values
  and **raw** targets (`rawBars`, `rawBass`, `rawMid`, `rawHigh`, `rawLoudness`, `beat`). Tuning constants: `AnalyzerConfig`.
- `Settings.kt`: **data-driven settings**. `Registry` lists `Param`s (Num, Toggle, Choice, ColorPick, ImageSlot) grouped
  in `Section`s per `Mode` (BARS, STAR). The settings UI is generated from this list. `Settings` stores values by string
  key (`nums`, `colors`, `images`); defaults come from the registry. To add a setting: add a `Param` line, read it in
  the renderer with `s.num("key")`, `s.flag`, `s.choice`, `s.color`, `s.image`. A section with `gateKey` only shows while that toggle is on.
- `Scene.kt`: `Scene` = list of `SceneObject(id, name, visible, Settings)` + background `Settings` + panel opacity;
  objects draw in list order (first = back). `SettingsStore` saves the scene as JSON in SharedPreferences (debounced).
- `VisualizerRenderer`: `update(scene, analyzer, dt)` advances per-object animation state (own attack/release smoothing,
  spin angles); `draw(scope, scene)` only paints (Compose DrawScope). Same code can later feed export.
  Keys starting `bg.` belong to the background; others to the selected object.
- `ImageStore`: copies picked images into app storage as PNG (max 1536 px, EXIF rotation fixed), async cache,
  files are deleted automatically when no object references them (VM `changed()` diffs image paths).
- `VisualizerViewModel`: owns player, analyzer, renderer, scene; `tick(dt)` runs every frame from `withFrameNanos`.
- UI: `VisualizerScreen` (full-screen canvas, tap toggles the floating panel, panel left/bottom depending on orientation),
  `SettingsPanel.kt` (`PanelBody`, colored `AccentCard`s, `NumControl` = slider + typed box, object list, source block, meters).

## 6. User's feature requests still to do (agreed plan)
5. DONE in milestone 5 (kept for reference). **Bars, two separate modes**:
   a) **Free bars**: the user moves each single bar independently (drag on screen) and customizes each bar on its own
      (color, image, size, which frequency it follows); also an "apply to all bars" shortcut with per-bar overrides.
   b) **Fit in a box**: bars sit inside a box whose four corners the user drags independently (free distort / perspective,
      like Photoshop free transform). Bars follow the quad; images in bars must be warped to it
      (idea: `android.graphics.Matrix.setPolyToPoly` with 4 points per bar cell, drawn via `drawIntoCanvas`).
   c) An **edit mode** for dragging objects (stars too) directly on screen, without clashing with tap-to-hide-panel.
   Stars already support multiple objects, independent settings, per-star frequency source and positions via sliders.
6. DONE in milestone 6 (generic App UI + Samsung template). Original notes: **Samsung Notes toolbar mode**: reference screenshot (ask the user to re-upload it, e.g. 76581.jpg). Toolbar icons left to right:
   keyboard, pen, highlighter, eraser, lasso (selected circle), AI sparkle | 4 color dots (black, dark red, light pink, green) |
   two line-thickness strokes | undo, redo | page-lock, handwriting-to-text, pen-tip/tape tool, rainbow pen, grid-of-circles "more".
   Top bar: back chevron, title "제목", book, plus, page-edit, fullscreen, three dots. Plan: redraw icons as sharp vectors
   (screenshot icons are only ~30 px), each icon assignable to a frequency band, individually movable/resizable/replaceable by images.
7. Optional: **pre-analysis of audio files** (analyze once, cache per-frame features, enables seek bar and repeatable animation; files only).
8. Polish: stage view (hide everything, full refresh rate), fixes from user testing, final build/install instructions.
9. Video export (the user wants it now). The user edits in **KineMaster Pro** (Android), which imports transparent
   video only as HEVC-with-alpha MP4, not PNG sequences. Plan: render offline at fixed fps with
   `renderer.update/draw` + `SongAnalysis.valuesAt`, encode H.264 with MediaCodec + MediaMuxer (add the song's audio
   track); options: solid green background (KineMaster chroma key) or black (Screen blend); PNG sequence for other
   editors; HEVC alpha needs research (Android encoders do not write alpha).

## 7. Open points / risks
- Milestone 4 has never been compiled or run. Expect possible compile errors; fix from the user's log lines.
- Default look values (analyzer tuning, sizes) are first guesses; adjust from user feedback.
- Typed number boxes use a text keyboard when a range includes negatives (number pads often lack a minus sign).
- The screen-capture dialog on Android 14+ may offer "single app"; "Entire screen" is the safe choice (not verified).

## 8. Suggested first message in the new chat
"Continue my Android music visualizer project. Read HANDOFF.md and the attached project zip first, then plan Milestone 5
(bars: free-bars mode + fit-in-distorted-box mode + on-screen edit mode). I'm attaching the Samsung Notes toolbar
screenshot for later. Tell me your plan before building."
(Attach: MusicVisualizer-M4.zip, HANDOFF.md, and the toolbar screenshot.)

## 9. Adding or changing features (read before editing)
The user will keep refining the app, so keep every change small and in its obvious place:
- **A new setting on an existing object:** add one `Param` line to the right `Section` in `Registry` (Settings.kt),
  then read it in `VisualizerRenderer` with `s.num/flag/choice/color/image/text("key")`. The panel, saving and
  typed-number boxes come for free. Keys must be unique; `bg.*` keys belong to the background/global settings.
- **A setting per bar / per UI element:** add it to `Registry.perBar` or `Registry.perElement` and read it with
  `s.num(BarLayout.key("el.name", i))`. Show/hide rules for the single-element card are in `SingleElement`
  (SettingsPanel.kt).
- **A new object type:** add a `Mode`, a section list in `Registry.modes`, `update*`/`draw*` functions in the renderer
  (and its `when (mode)` branches: update, draw, drawEditHandles, hitTest), and an add button in `ObjectList`.
- **A new built-in icon:** add a name to `IconLib.names` and a `when` branch in `IconLib.paint` (24 x 24 grid).
- **A new UI template:** add a function to `UiTemplates` (positions in screenshot pixels) and a button in `ObjectList`.
- **Audio tuning:** `AnalyzerConfig` constants; per-object response sliders are generated by `Registry.response`.
- **Moving a whole object:** use `Placement.offset` (Settings.kt); add the new object type there once.
- **Panel state that must survive hiding the panel:** `PanelMemory.int/flag(key, default)`, not rememberSaveable.
- **Hand-placed positions:** list position keys in `Registry.handPlaced` so the panel shows no slider for them.
- **The panel's look** (colours, shapes, text sizes, and the basic controls SmallButton, TabChips, ThinSlider,
  MiniSwitch, CheckMark, Chevron, EyeToggle, SectionCaption) lives in `PanelStyle.kt`. Restyle there, not in cards.
- **Never** rename an existing key without migrating it: saved scenes use the keys (unknown keys are dropped on load).
- Type-check in the sandbox (see project memory) before delivering; the user's GitHub Actions build is the real test.

