# Architecture of GlassCut

Written 2027-01-02 from the code on `main` and the owner's decisions. Where today's code differs, it is listed under "Today against this design".

## Context

The owner's requirements, in order of weight:
1. Black and white glass, looking like VN's screens.
2. Everything VN does, and more. Templates, music and AI features are left out.
3. Project files go out to his agent and come back.
4. It is verified that it works.
5. Do not over-engineer.

## The picture

```mermaid
flowchart TB
  agent["Owner's agent"] <-->|project file| data
  ui["UI: Compose screens"] -->|commands| model["Edit model: tracks, items, effects (plain Kotlin)"]
  model -->|state| ui
  model <--> data["Data: project files, drafts, assets"]
  model --> builder["Composition builder"]
  builder --> preview["Preview: CompositionPlayer"]
  builder --> export["Export: Transformer"]
  fx["Effect registry"] --> builder
```

## The parts

| Part | Job | Today |
|---|---|---|
| UI | Screens only. Sends commands, shows state | `MainActivity`, `Sheets`, `Tracks`, `LayerUi`, `HomeTools`, `Photo`, `Teleprompter`, `Glass` |
| Edit model | What the edit is, and every change to it, with undo | `Timeline`, `Layer`, `Titles`, `Moves`, parts of `EditorViewModel` |
| Composition builder | Turns the model into one Media3 `Composition` | inside `Exporter` |
| Effect registry | Each effect: id, settings, start, length, drawing | `Effects`, `Blend`, `Shade`, `Lut`, `Background`, `Transitions`, `Moves` |
| Preview | Plays the Composition | `Preview`, plus players in `MainActivity` |
| Data | Saving, project files, passwords, assets | `Drafts`, `Lock`, `Assets` |

## Decisions

1. **One renderer.** Preview and export both play the same `Composition`. Media3's [CompositionPlayer](https://developer.android.com/media/media3/transformer/compositionplayer) exists for this and takes what Transformer exports. It is still marked experimental (first in [Media3 1.9.0](https://android-developers.googleblog.com/2025/12/media3-190-whats-new.html)), so it is tried first on the hardest case (layers, text, transition, mixed sound) before the old preview is removed.
2. **Tracks.** The model follows the [OpenTimelineIO](https://opentimelineio.readthedocs.io/) shape: a timeline holds tracks, a track holds clips and gaps in order, with transitions between and effects on items. Captions and free text become one kind of item. Music becomes an ordinary sound on an audio track.
3. **Layering.** UI, domain and data layers with one-way data flow, as in the [Android app architecture guide](https://developer.android.com/topic/architecture). The edit model has no Android imports, so it is tested in seconds.
4. **One place per effect.** Adding an effect means adding one registry entry and its test. The old separate lists (clip effect, hits, filters, FX names) move into it.
5. **Versioned project files.** The file carries a version number. The app reads every older version. `docs/PROJECT_FORMAT.md` changes in the same pull request as the format.
6. **Proof.** Each effect and sound control is proven by reading the exported file. Emulator tests are split by capability and run in parallel, so one failure is found fast.

## How the main things happen

**An edit.** The screen sends a command. The model makes a new state and remembers the old one for undo. The screen redraws and the builder rebuilds the Composition.

**Export.** The same Composition goes to Transformer.

**Round trip.** The agent writes a project file. The owner opens it, edits, and saves changes only. The agent reads the change list.

## Today against this design

| Today | Problem | Change |
|---|---|---|
| Preview draws with ExoPlayer and screen overlays; export draws with Transformer | Every feature is built twice and the two can differ | Decision 1 |
| Clips, layers, texts, sounds and music are separate lists; captions and free text are two systems | No real tracks | Decision 2 |
| `EditorViewModel` is 725 lines and holds rules and screen state together | Hard to change safely | Decision 3 |
| Effects live in several lists and files | Zoom blur and motion blur have no clear home | Decision 4 |
| One emulator test file of about 1,800 lines, roughly 18 minutes a run | Slow to learn what broke | Decision 6 |
| Long text does not wrap; the caption box is one line | Text is cut off (issue #26) | Outcome O1 |

## Risks

- CompositionPlayer may not yet handle every case. If the trial fails, keep the present preview, still share the builder's effects, and record what failed.
- Moving Media3 from 1.5.1 can change behaviour. All tests must pass before anything else changes.
- HDR and 4K cannot be proven on the emulator. They need the owner's phone.
- Smooth slow motion and stabilising are heavy work for a phone. Measure on the owner's phone before promising speed.
