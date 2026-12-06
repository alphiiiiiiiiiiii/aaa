# Music Visualizer — Milestone 7

Open an audio file OR capture audio from other apps, and watch 48 frequency bars react. Also shows Bass / Mid / High / Loudness meters.
Tap the visualizer to hide or show the controls.

## Build the APK with GitHub Actions
1. Create a new repository on github.com (private is fine).
2. Upload ALL files from this folder (keep the folder structure, including the hidden-looking `.github` folder).
3. Open the repository's **Actions** tab. The "Build APK" workflow starts by itself (or press "Run workflow").
4. When it shows a green check, open that run and download **MusicVisualizer-debug-apk** at the bottom.
5. Unzip it, send `app-debug.apk` to your phone, tap it, and allow "install unknown apps" when asked.

If the run fails (red X), open it, copy the error text, and send it to Claude.

## Milestone 4
Scene of objects (Star, Sun = Star with rays, Bars), colored settings cards, floating overlay panel,
typed number boxes. All settings are saved automatically. See HANDOFF.md for the full project state.

## Milestone 5
Bars now have two layout modes: "Fit in box" (four-corner free-distort box, images warp with it) and
"Free bars" (every bar placed, rotated, sized and colored on its own). Each bar can follow its own frequency,
loudness, bass, mid or high. "Edit on screen" lets you drag stars, box corners, whole boxes and free bars.

## Milestone 6
"App UI" objects rebuild any app's interface and make every piece react to music: a frame with an optional reference
screenshot, and elements (35 built-in vector icons, circles, boxes, lines, text, pieces cut from the screenshot, or
your own images). "+ Samsung Notes toolbar" adds a ready-made template. New "Contrast" slider in Audio levels.

## Milestone 7
Opened audio files are analyzed once in the background (cached), then the visuals are read from that analysis:
exact, repeatable and seekable. Seek bar, skip ±10 s, loop, visual timing offset, and "Whole song" level scaling.
Live capture of other apps still works as before.
