# Reverse engineering: open-source video editors

Studied 2 January 2027 for GlassCut. Two kinds of evidence, never mixed:

- **Ran**: seen while the program was running (desktop: a Linux virtual screen; Android: an emulator on CI, `tools/` and the `reverse-engineering` workflow).
- **Code**: read from the source. Not proof of how it behaves.

## Coverage

| Editor | Platform | Ran | How far |
|---|---|---|---|
| Shotcut | desktop | yes | add, split, drag-overlap, filter panel. Preview stayed blank on the virtual screen |
| Kdenlive | desktop | yes | preview, add to timeline, split, effect and composition lists |
| OpenShot | desktop | yes | panels only, no clip on the timeline |
| Flowblade | desktop | yes | opening screen and filter list only |
| ClearCut | Android | yes | new project with a clip, most toolbar buttons and panels |
| Open Video Editor | Android | yes | editor with one clip, menus |
| LibreCuts | Android | partly | picker and editor with a clip; tools not tried (a system tip covered them; checking stopped at the owner's request) |
| Olive, OpenCut | desktop, web | no | |

No effect, transition or export was applied and judged on its output.

## How they behave

### Shotcut (Ran)
- Adding a clip appends to the track and moves the playhead to the end.
- Split cuts at the playhead.
- Dragging one clip over its neighbour makes a crossfade by itself; total length shrinks (8:00 to 6:20) and a tooltip shows the transition length. ![](shots/shotcut-auto-crossfade.png)
- A tooltip shows how far a clip has been dragged.
- Filters are grouped (favourites, video, audio, time, sets) with search. ![](shots/shotcut-filters.png)

Code: snapping distance 10 px, 4 px while trimming (`src/qml/views/timeline/Track.js`); small drags are ignored so a tap cannot nudge a clip. Every edit is a named, undoable command: append, insert, overwrite, lift, remove, group, move, trim, split, fade, transition, add/remove track, lock, mute, hide, detach audio, replace, align, change gain.

### Kdenlive (Ran)
- Offers to change the project's size and frame rate to match the first clip.
- One clip becomes a linked video block and audio block; a split cuts both. ![](shots/kdenlive-split-linked.png)
- Ready-made layouts for logging, editing, audio, effects, colour.

Code: snaps to the nearest point, Shift turns snapping off (`snapmodel.cpp`). Ripple tools (extract, lift, insert a zone), spacer, remove gaps, copy/paste, markers, enable/disable clips. About 93 effect definitions, 16 transitions.

### OpenShot (Ran)
- Panels for files, transitions, effects (picture thumbnails), emojis. ![](shots/openshot-transitions.png)
- Timeline toolbar has snapping, razor and markers. First-run tutorial.

Code: about 415 transition images, about 50 title templates.

### Flowblade (Ran)
- Bins, 5 video and 4 audio tracks. Filter list includes chroma key, luma key, crop, rotoscoping mask. ![](shots/flowblade-filters.png)

Code: about 144 filters.

### ClearCut (Ran)
- Starts from a template or blank. Tracks for text, video, audio, each collapsible, hideable, mutable.
- Tabs: Edit, Audio, Text, Color, FX, More. ![](shots/clearcut-editor.png)
- Preview: full screen, video scopes, composition guides, loop, frame back/forward.
- Audio panel: volume, fade in, fade out, voiceover. Text panel: add text, templates, captions, stickers, text to speech. Effects panel: categories, each effect a card. ![](shots/clearcut-effects.png)
- Undo, redo, duplicate, split, version history, markers.

Code: preview uses Media3 `CompositionPlayer` (1.11.1) and export uses `Transformer`, both from one composition builder. 37 transitions, 40 effects, 18 blend modes, 15 text animations, 5 mask shapes, 12 easings.

### Open Video Editor (Ran)
- One video at a time: play, frame step, jump 10 s, save project, export. Filters: trim, grayscale, invert, resolution, scale, rotate, text, crop.

Code: about 3,900 lines, Media3 `Transformer`.

### LibreCuts (Ran, partly)
- Get started, new or open project, pick a video. Bar: text, overlay, draw, audio, voice, subtitles, crop.

Code: processing by FFmpeg. Trim, speed, reverse, mirror, crop, keyframe, text, mask, merge, transition, colour filter, background audio, image overlay, subtitles, adjust, canvas background; proxy files and waveforms.

## Tools the editor must have

Taken from the editors above. "GlassCut" is from issue #1 and a search of its code.

| Tool | Seen in | GlassCut |
|---|---|---|
| Split, trim, delete, duplicate, reorder, undo | all full editors | has |
| Thumbnails on the clip | ClearCut, desktop | has |
| Snapping to edges, playhead, beats | Shotcut, Kdenlive, OpenShot | missing |
| Frame back and forward | Open Video Editor, ClearCut | missing |
| Full-screen preview | ClearCut, LibreCuts | missing |
| Loop playback | ClearCut | missing |
| Several video, text, audio tracks | Shotcut, Kdenlive, Flowblade, ClearCut | missing |
| Hide, lock, mute per track | desktop, ClearCut | missing |
| Audio waveforms | Shotcut, LibreCuts (code), ClearCut | missing |
| Timeline markers | Kdenlive, OpenShot, ClearCut | beat markers only |
| Overlap to make a transition | Shotcut | missing |
| Ripple, close gaps, copy/paste | Shotcut, Kdenlive (code) | not checked |
| Lighter copies for smooth editing (proxy) | Kdenlive, LibreCuts (code) | missing |
| Composition guides, scopes | ClearCut | missing |
| Version history | ClearCut | missing |

## Opinion

1. **One engine for preview and export.** GlassCut draws the preview one way and exports another, so they can differ. ClearCut shows the Android answer: one composition fed to both. Do this before adding more effects.
2. **Timeline next.** Several tracks, snapping, waveforms and frame stepping are what every serious editor has and GlassCut lacks.
3. **Keep every edit a named command** (Shotcut). It gives undo, the project file and the change list in one place.
4. **Do not copy code blindly.** Check each project's licence first.

## Not done

Gesture feel (drag, pinch, trim handles) on Android, export results, and every effect's look. These need their own runtime tests before they become software rules.
