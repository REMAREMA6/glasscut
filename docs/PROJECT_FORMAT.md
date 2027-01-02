# GlassCut project file

For anyone, or any AI agent, writing an edit outside the app.

A project file is a plain zip:

- `project.json`: the edit.
- `media_0`, `media_1`, ...: every video, sound, picture, LUT and font it uses, without extensions.

Inside `project.json`, a file is referred to by its name in the zip (`media_0`).

## Making one

Write `edit.json` as below, but give **paths** to your files instead of `media_N` names, then run:

    python3 tools/make_project.py edit.json project.zip

On the phone: home page, the folder icon next to **Projects**, choose the zip.
`tools/example.json` is a working example; the app's tests open it on every change.

## Rules

- All times are milliseconds. `id` numbers must be unique across clips, layers, sounds and titles.
- Anything not listed as required may be left out.
- Unknown fields are ignored without any warning, so check spellings.

## Top level

`ratio` ("original", "9:16", "1:1", "16:9", "4:5", "3:4", "4:3", "21:9"), `resolution` (short side in
pixels, 0 keeps the source), `fps` (0, 24, 30, 60), `background` ("black", or "picture:FILE"),
`beats` (list of times), and the lists `clips` (required), `sounds`, `titles`, `layers`.

## clips (the main track, played in order)

Required: `id`, `uri`, `source` (length of the file).

- Cut: `start`, `end` (times in the source), `speed`, `curve` (speeds at evenly spaced points).
- Sound: `muted`, `volume`, `pitch`, `soundFade`, `denoise`.
- Picture: `filter` ("none", "mono", "invert", "warm", "cool"), `brightness`, `contrast`, `saturation`
  (each -0.8 to 0.8), `rotation`, `flipped`, `fade`, `lut` (a .cube file),
  `cropLeft`, `cropTop`, `cropRight`, `cropBottom` (shares of the picture).
- `transition` into this clip: see `TRANSITIONS` in `Transitions.kt`. `transitionMs` is its length
  (100 to 3000, default 500).
- `effect`, one whole-clip effect: see `EFFECT_NAMES` in `Timeline.kt`.
- `keys`: keyframes, `{"at", "zoom", "x", "y", "turn"}`. `at` counts from the clip's start on the
  timeline. `x` 1 moves the picture right by half its width, `y` 1 up by half its height.
- `hits`: timed effects, `{"kind", "at", "length", "strength"}`; `kind` is "shake", "punch",
  "flash", "whip" or "glitch". Each starts at full strength and dies away. Several may overlap.

## sounds (each on its own, may overlap)

Required: `id`, `uri`, `start` (on the timeline), `length`.

`from` (where in the file to begin, e.g. the chorus), `volume` (1 is unchanged), `fadeIn`, `fadeOut`,
`points` (volume over time: `[[ms into the sound, level], ...]`), `name`.

Put the song here, not in `music` (which loops the whole file and cannot be trimmed).

## titles (text on its own timing)

Required: `id`, `text`, `start`, `length`.

`x`, `y` (-1 to 1, 0 is the middle, y upwards), `size` (letter height as a share of the frame height),
`color` ("#RRGGBB", or one per word separated by commas), `outline`, `glow` (shares of the letter
height), `shadow`, `spacing`, `anim` ("none", "fade", "pop", "rise"), `font` (a font file).

Word-by-word captions: one title per word, each with its own `start` and `length`.

## layers (pictures and videos on top)

Required: `id`, `uri` (a file, or "sticker:" followed by an emoji), `start`, `length`.

`video` (true for a video), `x`, `y`, `scale` (width as a share of the frame), `opacity`, `turn`,
`mask` ("none", "circle", "rounded"), `chroma` ("none", "green", "blue"), `blend`,
`keys` (`{"at", "x", "y", "scale", "turn", "opacity"}`).

## Music and volume

- `music` repeats to the end of the video. `musicVolume` (0 to 2, default 1), `musicFrom` (where in the
  file it starts, milliseconds), `musicFadeIn` and `musicFadeOut` (milliseconds) shape it.
- A clip's own sound takes `volumePoints`: `[[milliseconds into the clip, level], ...]`.

## Getting the edit back

In the editor: the **...** menu, **Save changes only**. The zip in Downloads holds no videos:

- `project.json`: the edit as it is now. Files appear by name, and `files` gives each one's size in bytes.
- `changes.txt`: one line for each thing added, removed, reordered or altered since the project was opened.

## Looks, masks and adjustment layers

A clip may have `look`, `mask`, `curvePoints`, `bass`, `mid`, `treble`, `reverb` and `voice`.

`look` is an object, or the name of a preset. Every field is optional:

- `exposure`, `temperature`, `tint`, `highlights`, `shadows`: -1 to 1
- `curve`: five output levels (0 to 1) for input 0, 0.25, 0.5, 0.75 and 1
- `shadowColor`, `midColor`, `highColor`: `#RRGGBB`; `#808080` changes nothing
- `grain`, `glow`, `vignette`, `sharpen`: 0 to 1
- `zoomBlur`, `motionBlur`, `rgbSplit`, `glitch`: 0 to 1, held for the whole item; `blurAngle` in degrees

A top-level `presets` object names looks: `{"presets": {"dusk": {"exposure": -0.3}}}`.

`mask`: `{"points": [[x, y], ...], "feather": 0.02, "invert": false, "keys": [{"at": ms, "dx": 0, "dy": 0, "scale": 1}]}`.
Points are shares of the picture from the top left. The look applies inside (outside with `invert`).
`keys` are tracking points set by hand, timed from the start of the clip or adjustment.

Top-level `adjustments`: `[{"id", "start", "length", "look", "mask", "track"}]`. Each changes everything
under it on the timeline; text stays on top.

## Speed, crop and hits

- `curvePoints`: `[[place, speed], ...]`, place from 0 to 1 along the clip's used part. Replaces `curve`.
- Clip `keys` also take `cropLeft`, `cropTop`, `cropRight`, `cropBottom`: shares of the frame blacked out.
- `hits` kinds: `shake`, `punch`, `flash`, `whip`, `glitch`, `zoomblur`, `motionblur`.

## Tracks and sound

- Sounds, titles, layers and adjustments take `track` (row from 1; 0 or absent: first free row). Higher
  layer rows draw on top. Items may overlap in time.
- Video layers take `from`: milliseconds into the file where they start.
- Sounds take `bass`, `mid`, `treble` (-12 to 12 dB), `reverb` (0 to 1), `voice` and `duck`.
  `duck` below 1 lowers that sound to that level while any sound or clip with `voice` is heard.

## Transitions

`transition`: `none`, `dissolve`, `black`, `white`, `slide`, `slideright`, `slideup`, `slidedown`, `wipe`,
`wiperight`, `wipeup`, `wipedown`, `circle`, `blinds`, `checker`, `clock`, `spin`, `shrink`, `squeeze`,
`split`, `zoom`. `transitionMs`: 100 to 3000.
