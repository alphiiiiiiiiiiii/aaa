# Editor build plan (branch motion-lab)

Status legend: [x] written and type-checked, awaiting your test on the tablet · [ ] still to build.
How the parts connect: ARCHITECTURE.md. Resume rule: if a session runs out, continue from the first [ ] below.

## Phase 1: editor core
- [x] Projects: new / open / copy / delete, auto-save every 2 s, undo / redo
- [x] Frame-based timeline at 24 / 30 / 60 fps, timecode mm:ss:ff, ±1 frame buttons, zoom
- [x] Layers: hide, solo, lock, reorder, duplicate, groups and parenting
- [x] Keyframes on every number, easing (linear, smooth, in, out, back, elastic, hold, sine), snap to frames / beats
- [x] On-stage drag / rotate / scale with snap guides, 15° rotation snap, align buttons
- [x] Inspector with opt-in Music reaction (amount 0 = static by default; source and target)
- [x] Beat and section markers from Song analysis, your own markers
- [x] Aspect presets 16:9 / 9:16 / 1:1 with safe areas
## Phase 2: text and lyrics
- [x] Text layer, font import, text presets in/out (fade, fade up, blur in, pop, cascade, typewriter, slide, drop, tracking), highlight box
- [x] Lyrics: paste text, tap-along sync from the playhead, .lrc import (line and word timing), per-frame nudge
## Phase 3: layers for your go-to style
- [x] Image, video (trim, speed, loop), frame sequence (loop / bounce / once), S Pen drawing
- [x] Scribble generator (draw-on), glyph scatter, ink splatter, glitch blocks, shapes with draw-on
- [x] Every motion engine as a Generator layer (sparkles, rain, clouds, light rays, 3D grid, wireframe, attractor, physics balls, beat bursts, line wave, arc bars, stripe wipe)
## Phase 4: effects
- [x] Per layer: glow, blur, invert, RGB split, tint, track matte (in / out)
- [x] Adjustment layers: colour grade, film finish, flash, invert, RGB split on everything below
- [x] Cut list: switch shots on beats / every N frames / markers
- [x] Light rays blocked by layers ("blocks light")
- [x] Motion blur on export
- [x] Depth-of-field blur (layer Depth + project Focus / Blur strength, keyframeable rack focus)
- [x] Text on a path (arc, circle, wave; Slide along)
## Phase 5: output
- [x] MP4 export with the song's audio, PNG sequence (optionally transparent)
- [x] Templates (built-in + save your own), palette from album cover + recolour
## After the editor (kept on the list)
- [ ] Character rig, AI in-betweening, on-tablet stem separation, real 3D models, PNG panel skins
