# GlassCut software rules

What GlassCut must do, written before it is built. CI runs the named test against the running app;
a rule whose test fails is not met.

Source of every rule: the owner's request of 2 January 2027 (a declared contract, not yet proof).
A rule becomes **Supported** only when its test passes on the emulator.
Format follows REMAREMA6/software-rules (declared contract, evidence, status).

Scope: the Android app, checked on an API 34 emulator. Not covered: how effects look to the eye,
gesture feel, and real phones.

## Rules

| ID | Rule | Test | Status |
|---|---|---|---|
| GC-01 | A project file may hold several overlay, text and sound items over the same time. Each has its own track, start and length, and on screen no two items on one track row cover each other. A video overlay can start part-way into its file. | `RulesTest.lanes*`, `EditorTest.rule01_tracks` | Supported |
| GC-02 | A dragged or trimmed edge within 150 ms of a beat, cut, playhead or another edge lands exactly on it. | `RulesTest.snap*`, `EditorTest.rule02_dragTrimSnap` | Supported |
| GC-03 | Sounds and clips show their waveform on the timeline. | `EditorTest.rule02_dragTrimSnap` | Supported |
| GC-04 | A sound with `duck` below 1 is that much quieter while a sound or clip marked `voice` is heard, and comes back after. | `RulesTest.duck*`, `EditorTest.rule04_duck` | Supported |
| GC-05 | `bass`, `mid`, `treble` (dB) and `reverb` (0 to 1) change a sound's export. Zero changes nothing. Sounds may overlap. A sound saved to the library can be added again. | `RulesTest.tone*`, `EditorTest.rule05_toneAndLibrary` | Supported |
| GC-06 | The hits `zoomblur`, `motionblur`, `whip`, `glitch`, `flash` and `shake` change the exported picture at their start and have died away by their end. | `EditorTest.rule06_hits` | Supported |
| GC-07 | Every listed transition shows part of the old picture half-way through and only the new one after `transitionMs`. | `EditorTest.rule07_transitions` | Supported |
| GC-08 | A speed curve is a list of points (place, speed) that can be moved, added and removed; the clip's length follows it. | `RulesTest.curve*`, `EditorTest.rule08_curve` | Supported |
| GC-09 | Keyframes move, enlarge and crop a main clip over time. | `EditorTest.rule09_cropOverTime` | Supported |
| GC-10 | Curve, colour wheels, exposure, shadows, highlights, temperature and tint change the exported picture in the named direction. | `EditorTest.rule10_colour` | Supported |
| GC-11 | Grain, glow, vignette and sharpen each change the exported picture. Vignette darkens corners and not the middle. | `EditorTest.rule11_texture` | Supported |
| GC-12 | An adjustment layer changes every clip under it during its time and nothing outside it. Text stays on top, unchanged. | `EditorTest.rule12_adjustment` | Supported |
| GC-13 | A hand-drawn mask limits a look to inside it (or outside, inverted) and follows tracking points set by hand. | `RulesTest.mask*`, `EditorTest.rule13_mask` | Supported |
| GC-14 | A look saved as a preset can be applied to another clip, and a project file can name presets. | `EditorTest.rule14_presets` | Supported |
| GC-15 | Text has no length or line limit in either text box, and wraps so it never runs past the picture. | `RulesTest.wrappedTextNeverRunsPastTheWidth`, `EditorTest.rule15_longText` | Supported |
| GC-16 | The preview uses the same picture code as the export for looks, masks and adjustment layers. | `EditorTest.rule10_colour` | Supported |
| GC-17 | A project file using every field above opens, and survives saving and reopening unchanged. | `EditorTest.rule17_projectFile` | Supported |
